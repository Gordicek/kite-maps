@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.kite.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AssistantOutingScreen(
    model: AppModel,
    session: AssistantSession,
    initial: String,
    onBack: () -> Unit,
    onMap: (SavedPlan) -> Unit,
) {
    var request by remember { mutableStateOf(initial) }
    var followUp by remember { mutableStateOf("") }
    var plan by remember { mutableStateOf<OutingPlanner.Measured?>(if (initial.isBlank()) model.lastOutingPlan else null) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Přehled & AI, 1 = Zastávky, 2 = Upravit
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
        if (status != null || draft.visits.isEmpty()) return
        status = kt("Calculating travel times…", "Počítám časy přesunů…")
        error = null
        scope.launch {
            try {
                val measured = calculator.measure(draft)
                plan = measured
                model.lastOutingPlan = measured
                saved = false
                if (initialMeasure) selectedTab = 0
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

    BackHandler(onBack = onBack)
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
                val modeIcon = when (draft.request.mode) {
                    TravelMode.WALK -> Icons.Filled.DirectionsWalk
                    TravelMode.BIKE -> Icons.Filled.DirectionsBike
                    TravelMode.DRIVE -> Icons.Filled.DirectionsCar
                }
                val modeLabel = when (draft.request.mode) {
                    TravelMode.WALK -> kt("Walking", "Pěšky")
                    TravelMode.BIKE -> kt("Cycling", "Na kole")
                    TravelMode.DRIVE -> kt("Driving", "Autem")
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

                        // Compact interactive itinerary preview on Overview tab
                        item("mini-stops") {
                            Surface(color = interfaceSurface, shape = MaterialTheme.shapes.extraLarge) {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            kt("Stops at a glance", "Přehled zastávek"),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = primaryText,
                                            modifier = Modifier.weight(1f),
                                        )
                                        TextButton({ selectedTab = 1 }) {
                                            Text(kt("Edit stops", "Upravit zastávky"))
                                        }
                                    }
                                    result.visits.forEachIndexed { idx, visit ->
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { selectedTab = 1 }
                                                .padding(vertical = 4.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(
                                                Modifier.size(26.dp).clip(CircleShape).background(interfaceAccent),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text("${idx + 1}", color = interfaceOnAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                            Column(Modifier.weight(1f)) {
                                                Text(visit.candidate.place.name, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                if (visit.candidate.reason.isNotBlank()) {
                                                    Text(visit.candidate.reason, style = MaterialTheme.typography.bodySmall, color = secondaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                            Text(
                                                AssistantOuting.clock(visit.arrival),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = interfaceAccentText,
                                            )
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
                                    Row(
                                        Modifier.padding(start = 18.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            "↓ ${Fmt.duration(visit.legSeconds)} · ${Fmt.distance(visit.legDistance)}",
                                            color = secondaryText,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                Surface(color = interfaceSurface, shape = MaterialTheme.shapes.extraLarge) {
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
                                                IconButton({ move(index - 1) }, Modifier.size(36.dp), enabled = status == null && index > 0) {
                                                    Icon(Icons.Filled.KeyboardArrowUp, kt("Move earlier", "Posunout výš"))
                                                }
                                                IconButton({ move(index + 1) }, Modifier.size(36.dp), enabled = status == null && index < result.visits.lastIndex) {
                                                    Icon(Icons.Filled.KeyboardArrowDown, kt("Move later", "Posunout níž"))
                                                }
                                                IconButton(
                                                    { measure(draft.copy(visits = draft.visits.filterIndexed { i, _ -> i != index })) },
                                                    Modifier.size(36.dp),
                                                    enabled = status == null && draft.visits.size > 1,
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
                                                modifier = Modifier.height(32.dp),
                                            ) { Text("-15m", fontSize = 12.sp) }
                                            FilledTonalButton(
                                                onClick = {
                                                    val longer = (visit.candidate.visitMinutes + 15).coerceAtMost(180)
                                                    measure(draft.copy(visits = draft.visits.mapIndexed { i, c -> if (i == index) c.copy(visitMinutes = longer) else c }))
                                                },
                                                enabled = status == null && visit.candidate.visitMinutes < 180,
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                                modifier = Modifier.height(32.dp),
                                            ) { Text("+15m", fontSize = 12.sp) }
                                        }
                                    }
                                }
                            }
                        }
                        draft.finish?.let { end ->
                            item("finish") {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (result.finishLegSeconds > 15.0 || result.finishLegDistance > 30.0) {
                                        Text(
                                            "↓ ${Fmt.duration(result.finishLegSeconds)} · ${Fmt.distance(result.finishLegDistance)}",
                                            color = secondaryText,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(start = 18.dp),
                                        )
                                    }
                                    Surface(color = interfaceSurface, shape = MaterialTheme.shapes.extraLarge) {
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
                                            )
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

        // Pinned bottom action bar when a trip plan is ready — always reachable & respects nav bar!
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { onMap(result.savedPlan()) },
                        modifier = Modifier.weight(1f).height(48.dp),
                        enabled = status == null,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Filled.Map, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(kt("Show on map", "Zobrazit na mapě"), fontWeight = FontWeight.Bold)
                    }
                    FilledTonalButton(
                        onClick = {
                            model.saveRoadPlan(result.savedPlan())
                            saved = true
                        },
                        modifier = Modifier.height(48.dp),
                        enabled = status == null && !saved,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(if (saved) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (saved) kt("Saved", "Uloženo") else kt("Save", "Uložit"), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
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
