package app.kite.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.kite.*
import app.kite.core.*
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AssistantOutingScreen(model: AppModel, session: AssistantSession, initial: String,
                                   onBack: () -> Unit, onMap: (SavedPlan) -> Unit) {
    var request by remember { mutableStateOf(initial) }
    var followUp by remember { mutableStateOf("") }
    var plan by remember { mutableStateOf<OutingPlanner.Measured?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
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

    fun measure(draft: OutingPlanner.Draft, initial: Boolean = false) {
        if (status != null || draft.visits.isEmpty()) return
        status = kt("Calculating travel times…", "Počítám časy přesunů…")
        error = null
        scope.launch {
            try {
                plan = calculator.measure(draft)
                saved = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = fail(e)
                if (initial) plan = null
            } finally {
                status = null
            }
        }
    }

    fun submit(words: String) {
        if (words.isBlank() || status != null) return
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
                    OutingPlanner.find(profile, words, model.viewport.first, model.userLatLng, source, locale.toLanguageTag(),
                        LocalDateTime.now())
                }
                status = null
                measure(draft, initial = true)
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
                measure(updated, initial = false)
            } catch (e: CancellationException) {
                status = null
                throw e
            } catch (e: Exception) {
                status = null
                error = fail(e)
            }
        }
    }

    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, kt("Back", "Zpět")) }
            Text(kt("Plan a day trip", "Naplánovat výlet"), style = MaterialTheme.typography.headlineSmall,
                color = primaryText, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item("request") {
                Surface(color = interfaceSurface, shape = MaterialTheme.shapes.extraLarge) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        AssistantInput(request, { request = it }, kt("Where and for how long?", "Kam a na jak dlouho?"),
                            submit = ::submit, voiceFailure = { error = kt("Voice input is unavailable.", "Hlasové zadávání není dostupné.") })
                        if (plan == null && status == null) Text(
                            kt("Saturday, four hours walking in Opava. History, coffee and finish at the station.",
                                "V sobotu čtyři hodiny pěšky po Opavě. Historie, káva a konec u nádraží."),
                            color = secondaryText, style = MaterialTheme.typography.bodySmall)
                        Button({ submit(request) }, Modifier.fillMaxWidth(), enabled = request.isNotBlank() && status == null) {
                            Text(kt("Create itinerary", "Sestavit výlet"))
                        }
                        status?.let {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(it, color = secondaryText, style = MaterialTheme.typography.bodySmall)
                        }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            val result = plan
            if (result != null) {
                val draft = result.draft
                val date = draft.request.departure.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
                item("summary") {
                    Surface(color = interfaceSurface, shape = MaterialTheme.shapes.large) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            val start = AssistantOuting.clock(draft.request.departure)
                            val end = AssistantOuting.clock(result.finishAt)
                            val mode = when (draft.request.mode) {
                                TravelMode.WALK -> kt("Walking", "Pěšky")
                                TravelMode.BIKE -> kt("Cycling", "Na kole")
                                TravelMode.DRIVE -> kt("Driving", "Autem")
                            }
                            Text(draft.title, style = MaterialTheme.typography.titleLarge, color = primaryText)
                            Text("$date · $start–$end · $mode", color = primaryText)
                            Text("${Fmt.duration(result.totalMinutes * 60.0)} · ${Fmt.distance(result.distance)}", color = secondaryText)
                            Text(kt("Start at ${draft.start.name}", "Start • ${draft.start.name}"), color = secondaryText)
                            if (result.totalMinutes > draft.request.budgetMinutes) {
                                Text(kt("This plan exceeds your time budget.", "Výlet přesahuje zadaný čas."),
                                    color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                itemsIndexed(result.visits, key = { _, visit -> visit.candidate.place.id }) { index, visit ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (visit.legSeconds > 15.0 || visit.legDistance > 30.0) {
                            Text(
                                "↓ ${Fmt.duration(visit.legSeconds)} · ${Fmt.distance(visit.legDistance)}",
                                color = secondaryText,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(start = 16.dp),
                            )
                        }
                        Surface(color = interfaceSurface, shape = MaterialTheme.shapes.large) {
                            Column(
                                Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${index + 1}. ${visit.candidate.place.name}", fontWeight = FontWeight.Bold, color = primaryText)
                                        val meta = listOfNotNull(
                                            visit.candidate.place.category,
                                            visit.candidate.place.rating?.let { "★ ${String.format(java.util.Locale.US, "%.1f", it)}" },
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
                                    IconButton({ move(index - 1) }, enabled = status == null && index > 0) {
                                        Icon(Icons.Filled.KeyboardArrowUp, kt("Move earlier", "Posunout výš"))
                                    }
                                    IconButton({ move(index + 1) }, enabled = status == null && index < result.visits.lastIndex) {
                                        Icon(Icons.Filled.KeyboardArrowDown, kt("Move later", "Posunout níž"))
                                    }
                                    IconButton({ measure(draft.copy(visits = draft.visits.filterIndexed { i, _ -> i != index })) },
                                        enabled = status == null && draft.visits.size > 1) {
                                        Icon(Icons.Filled.Close, kt("Remove stop", "Odebrat zastávku"))
                                    }
                                }
                                if (visit.candidate.reason.isNotBlank()) {
                                    Text(visit.candidate.reason, color = primaryText, style = MaterialTheme.typography.bodySmall)
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    val opening = when (visit.opening) {
                                        AssistantOuting.Opening.OPEN -> kt("Open at planned time", "Otevřeno v době návštěvy")
                                        AssistantOuting.Opening.CLOSED -> kt("Outside opening hours", "Mimo otevírací dobu")
                                        AssistantOuting.Opening.UNKNOWN -> kt("Hours unverified", "Otevírací doba neověřena")
                                    }
                                    Text(
                                        opening,
                                        color = if (visit.opening == AssistantOuting.Opening.CLOSED) MaterialTheme.colorScheme.error else secondaryText,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = {
                                            val shorter = (visit.candidate.visitMinutes - 15).coerceAtLeast(10)
                                            measure(draft.copy(visits = draft.visits.mapIndexed { i, c -> if (i == index) c.copy(visitMinutes = shorter) else c }))
                                        },
                                        enabled = status == null && visit.candidate.visitMinutes > 10,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    ) { Text("-15m") }
                                    TextButton(
                                        onClick = {
                                            val longer = (visit.candidate.visitMinutes + 15).coerceAtMost(180)
                                            measure(draft.copy(visits = draft.visits.mapIndexed { i, c -> if (i == index) c.copy(visitMinutes = longer) else c }))
                                        },
                                        enabled = status == null && visit.candidate.visitMinutes < 180,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    ) { Text("+15m") }
                                }
                            }
                        }
                    }
                }
                draft.finish?.let { end ->
                    item("finish") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (result.finishLegSeconds > 15.0 || result.finishLegDistance > 30.0) {
                                Text(
                                    "↓ ${Fmt.duration(result.finishLegSeconds)} · ${Fmt.distance(result.finishLegDistance)}",
                                    color = secondaryText,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(start = 16.dp),
                                )
                            }
                            Surface(color = interfaceSurface, shape = MaterialTheme.shapes.large) {
                                Text(
                                    "${AssistantOuting.clock(result.finishAt)} · ${kt("Finish", "Cíl")}: ${end.name}",
                                    Modifier.fillMaxWidth().padding(14.dp),
                                    color = primaryText,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
                item("refine") {
                    Surface(color = interfaceSurface, shape = MaterialTheme.shapes.extraLarge) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                kt("Refine itinerary with AI", "Upravit výlet běžnou řečí"),
                                color = interfaceAccentText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            AssistantInput(
                                value = followUp,
                                onChange = { followUp = it },
                                label = kt("e.g. Keep the castle, swap museum for lunch", "např. Nech hrad, vynech muzeum a přidej oběd"),
                                submit = ::submitRefine,
                                voiceFailure = { error = kt("Voice input is unavailable.", "Hlasové zadávání není dostupné.") },
                            )
                            OutlinedButton(
                                onClick = { submitRefine(followUp) },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = followUp.isNotBlank() && status == null,
                            ) {
                                Text(kt("Update trip", "Upravit plán"))
                            }
                        }
                    }
                }
                item("actions") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button({ onMap(result.savedPlan()) }, Modifier.weight(1f), enabled = status == null) {
                            Icon(Icons.Filled.Map, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(kt("Show on map", "Zobrazit na mapě"))
                        }
                        OutlinedButton({
                            model.saveRoadPlan(result.savedPlan())
                            saved = true
                        }, enabled = status == null && !saved) { Text(if (saved) kt("Saved", "Uloženo") else kt("Save", "Uložit")) }
                    }
                }
            }
        }
    }
}
