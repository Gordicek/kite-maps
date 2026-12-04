@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

@Composable
internal fun AssistantSettingsPage() {
    val scope = rememberCoroutineScope()
    val ready = AssistantSettings.ready
    if (!ready) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    var provider by remember { mutableStateOf(AssistantSettings.selected) }
    val original = AssistantSettings.profile(provider)
    var model by remember(provider) { mutableStateOf(original.model) }
    var baseUrl by remember(provider) { mutableStateOf(original.baseUrl) }
    var secret by remember(provider) { mutableStateOf(original.key) }
    var running by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val draft = AiProfile(provider, model.trim(), secret.trim(), baseUrl.trim())
    AssistantIntro(Icons.Filled.AutoAwesome, kt("AI in Kite", "AI v Kite"),
        kt("Search by voice or ask about a place using your own API key.",
            "Hledejte hlasem nebo se ptejte na místa pomocí vlastního API klíče."))
    SettingsGroup(kt("Features", "Funkce")) {
        ListItem(
            headlineContent = { Text(kt("Enable AI", "Zapnout AI"), color = primaryText) },
            supportingContent = { Text(kt("Smart search, route stops and place summaries", "Chytré hledání, zastávky po cestě a shrnutí míst"), color = secondaryText) },
            trailingContent = { Switch(AssistantSettings.enabled, AssistantSettings::changeEnabled) },
            colors = ListItemDefaults.colors(containerColor = interfaceSurface),
        )
    }
    SettingsGroup(kt("AI provider", "Poskytovatel AI")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AiProvider.entries.forEach { option ->
                    FilterChip(provider == option, { provider = option; message = null },
                        { Text(if (option == AiProvider.COMPATIBLE) kt("Custom server", "Vlastní server") else option.label) },
                        enabled = !running)
                }
            }
            val changed = original.model != draft.model || original.baseUrl != draft.baseUrl || original.key != draft.key
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(if (original.valid) Icons.Filled.CheckCircle else Icons.Filled.Key, null,
                    Modifier.size(19.dp), tint = if (original.valid) interfaceAccentText else secondaryText)
                Text(when {
                    original.valid && changed -> kt("Key saved · changes pending", "Klíč uložený · změny čekají na uložení")
                    original.valid -> kt("Key saved on this device", "Klíč je uložený v tomto zařízení")
                    else -> kt("No key saved for this provider", "Pro tohoto poskytovatele není uložený klíč")
                }, color = primaryText, style = MaterialTheme.typography.bodyMedium)
            }
            if (provider == AiProvider.COMPATIBLE) {
                OutlinedTextField(baseUrl, { baseUrl = it; message = null }, Modifier.fillMaxWidth(), enabled = !running,
                    singleLine = true, label = { Text(kt("Server URL", "Adresa serveru")) },
                    placeholder = { Text("https://api.openai.com/v1") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                Text(kt("For local Ollama use http://127.0.0.1:11434/v1 and enter ollama as the key. Remote servers use HTTPS.",
                    "Pro místní Ollama zadejte http://127.0.0.1:11434/v1 a jako klíč napište ollama. Vzdálené servery používají HTTPS."),
                    color = secondaryText, style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(model, { model = it; message = null }, Modifier.fillMaxWidth(), enabled = !running,
                singleLine = true, label = { Text(kt("Model ID", "ID modelu")) })
            OutlinedTextField(secret, { secret = it; message = null }, Modifier.fillMaxWidth(), enabled = !running,
                singleLine = true, label = { Text(kt("API key", "API klíč")) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !running && (draft.valid || original.key.isNotEmpty() && secret.isBlank()), onClick = {
                    scope.launch {
                        running = true
                        message = null
                        try {
                            AssistantSettings.save(draft)
                            message = if (draft.key.isBlank()) kt("Key removed.", "Klíč byl odstraněn.")
                                else kt("Profile saved.", "Profil uložen.")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            message = kt("The key could not be stored on this device.", "Klíč se v zařízení nepodařilo uložit.")
                        } finally {
                            running = false
                        }
                    }
                }) { Text(kt("Save profile", "Uložit profil")) }
                OutlinedButton(enabled = !running && draft.valid, onClick = {
                    scope.launch {
                        running = true
                        message = null
                        try {
                            MapAssistant.test(draft)
                            message = kt("The model answered successfully.", "Model úspěšně odpověděl.")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            message = assistantError(e)
                        } finally {
                            running = false
                        }
                    }
                }) { Text(kt("Test key", "Otestovat klíč")) }
            }
            if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
            message?.let { Text(it, color = primaryText) }
            Text(kt("Kite sends the request and relevant place data to the chosen provider only when you use an AI action. Place context can also look up a geotagged Wikipedia article. API keys stay on this device.",
                "Kite posílá dotaz a související údaje o místech vybranému poskytovateli jen po použití AI funkce. Kontext místa může dohledat článek na Wikipedii. API klíče zůstávají v tomto zařízení."),
                color = secondaryText, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun AssistantResultReason(reason: String) {
    if (reason.isBlank()) return
    Surface(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
        shape = MaterialTheme.shapes.medium, color = interfaceAccent.copy(alpha = 0.11f)) {
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(16.dp), tint = interfaceAccentText)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(kt("AI suggestion", "Návrh AI"), color = interfaceAccentText,
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(reason, color = primaryText, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private data class NearbyMatch(val place: Place, val reason: String?)

@Composable
internal fun NearbyAssistant(
    model: AppModel, session: AssistantSession, initial: String, submitOnOpen: Boolean,
    onBack: () -> Unit, onPlace: (Place) -> Unit,
) {
    var words by remember { mutableStateOf(initial) }
    var results by remember { mutableStateOf<List<NearbyMatch>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    fun submit(input: String) {
        val request = input.trim()
        if (request.isEmpty() || job?.isActive == true) return
        keyboard?.hide()
        focus.clearFocus()
        error = null
        results = null
        loading = true
        val viewport = model.viewport
        val center = model.userLatLng ?: viewport.first
        val source = if (AppSettings.noGoogle) SearchSource.OSM else AppSettings.searchSource
        val language = AppSettings.language.locale.toLanguageTag()
        job = scope.launch {
            try {
                session.run { profile ->
                    val intent = MapAssistant.quickQuery(request, language) ?: MapAssistant.parse(profile, request, language)
                    val radius = (viewport.second ?: 16_000.0).coerceIn(12_000.0, 25_000.0)
                    val candidates = nearbyAssistantPlaces(intent, source, center, radius) { batch ->
                        results = batch.take(12).map { NearbyMatch(it, null) }
                    }
                    val ranked = if (intent.nearest) emptyList() else try {
                        withTimeoutOrNull(2_500) { MapAssistant.rank(profile, request, language, candidates) }.orEmpty()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                    val byId = ranked.associate { candidates[it.index].id to it.reason.takeIf(String::isNotBlank) }
                    // Keep the displayed ordering stable once results are available under the user's finger.
                    val reading = list.isScrollInProgress || list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0
                    val ordered = if (!reading) emptyList() else results.orEmpty().map { it.place.id }.mapNotNull { id ->
                        candidates.firstOrNull { it.id == id }
                    }
                    val remainder = (ranked.map { candidates[it.index] } + candidates).distinctBy(Place::id)
                    results = (if (intent.nearest) candidates else (ordered + remainder).distinctBy(Place::id))
                        .take(12).map { NearbyMatch(it, byId[it.id]) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = assistantError(e)
            } finally {
                loading = false
            }
        }
    }
    LaunchedEffect(Unit) { if (submitOnOpen) submit(initial) }
    LaunchedEffect(loading, results == null) { if (loading && results == null) list.scrollToItem(0) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, localizeLabel("Back")) }
            Text(kt("Smart place search", "Chytré hledání míst"), color = primaryText,
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
            verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 28.dp)) {
            item("query") {
                Surface(color = interfaceSurface, shape = MaterialTheme.shapes.extraLarge) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        AssistantInput(words, { words = it }, kt("What are you looking for?", "Co hledáte v okolí?"),
                            submit = ::submit, voiceFailure = { error = voiceUnavailable() })
                        Button({ submit(words) }, Modifier.fillMaxWidth(), enabled = words.isNotBlank() && !loading) {
                            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(kt("Find places", "Najít místa"))
                        }
                        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
            val matches = results
            if (matches == null && !loading && error == null) item("example") {
                AssistantIntro(Icons.Filled.AutoAwesome, kt("Try a specific request", "Zkuste konkrétní dotaz"),
                    kt("A bouldering gym nearby or the nearest Shell station.",
                        "Třeba boulderová stěna v okolí nebo nejbližší čerpací stanice Shell."))
            }
            if (matches?.isEmpty() == true) item("empty") {
                Text(kt("No matching places in this area.", "V této oblasti se nenašla odpovídající místa."),
                    Modifier.padding(12.dp), color = secondaryText)
            }
            items(matches.orEmpty(), key = { "ai:${it.place.id}" }) { match ->
                Surface(color = interfaceSurface, shape = MaterialTheme.shapes.large) {
                    Column {
                        PlaceResultSummary(match.place, onOpen = { onPlace(match.place) }) {
                            Icon(Icons.Filled.ArrowForward, null, Modifier.size(18.dp), tint = interfaceAccentText)
                        }
                        match.reason?.let { AssistantResultReason(it) }
                    }
                }
            }
        }
    }
}

private suspend fun nearbyAssistantPlaces(
    intent: AssistantQuery, source: SearchSource, center: LatLng, radius: Double,
    publish: (List<Place>) -> Unit,
): List<Place> = coroutineScope {
    val searches = buildList<suspend () -> List<Place>> {
        if (source != SearchSource.OSM) intent.terms.forEach { term ->
            add { GoogleClient.shared.quickSearch(term, center, radius * 2) }
        }
        if (source != SearchSource.GOOGLE) {
            if (intent.climbingGym) add { OutdoorData.climbingGyms(center, radius) }
            intent.terms.take(if (source == SearchSource.OSM) 3 else 2).forEach { term ->
                add { OpenPlaceSearch.search(term, center, radius * 2) }
            }
        }
    }
    val batches = Channel<List<Place>>(searches.size)
    val jobs = searches.map { search ->
        launch {
            val found = try {
                withTimeoutOrNull(7_500) { search() }.orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            batches.send(found)
        }
    }
    val found = mutableListOf<Place>()
    var current = emptyList<Place>()
    var received = 0
    var published = false
    val deadline = android.os.SystemClock.elapsedRealtime() + 8_000
    try {
        while (received < searches.size) {
            val remaining = deadline - android.os.SystemClock.elapsedRealtime()
            val wait = if (published) minOf(remaining, 1_400) else remaining
            val batch = withTimeoutOrNull(wait.coerceAtLeast(1)) { batches.receive() } ?: break
            received++
            if (batch.isEmpty()) continue
            found += batch
            current = OutdoorData.combine(found.filter { it.source == "google" }, found.filterNot { it.source == "google" })
                .asSequence().filter(intent::matches)
                .map { it.copy(distanceMeters = center.distanceTo(it.location)) }
                .filter { (it.distanceMeters ?: Double.MAX_VALUE) <= radius }
                .sortedBy { it.distanceMeters }.take(24).toList()
            if (!published && current.isNotEmpty()) {
                publish(current)
                published = true
            }
        }
    } finally {
        jobs.forEach { it.cancel() }
        batches.cancel()
    }
    current
}

@Composable
private fun AssistantIntro(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer,
        shape = MaterialTheme.shapes.extraLarge) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(25.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(detail, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun AssistantInput(
    value: String, onChange: (String) -> Unit, label: String, submit: (String) -> Unit, voiceFailure: () -> Unit,
) {
    val dictate = rememberDictation({ onChange(it); submit(it) }, voiceFailure)
    OutlinedTextField(value, { onChange(it.take(500)) }, Modifier.fillMaxWidth(), label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit(value) }),
        trailingIcon = { IconButton(dictate) { Icon(Icons.Filled.Mic, kt("Ask by voice", "Zeptat se hlasem")) } })
}

@Composable
internal fun AssistantChip(onClick: () -> Unit) {
    AssistChip(onClick, { Text("AI") }, leadingIcon = { Icon(Icons.Filled.AutoAwesome, null, Modifier.size(16.dp)) })
}

@Composable
internal fun PlaceAssistantCard(place: Place, reviews: List<PlaceReview>?) {
    val session = AssistantSettings.session ?: return
    key(session, place.id) {
        var loading by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        var reviewSummary by remember { mutableStateOf(emptyList<String>()) }
        var summarizedCount by remember { mutableIntStateOf(0) }
        var context by remember { mutableStateOf(emptyList<String>()) }
        val scope = rememberCoroutineScope()
        val language = AppSettings.language.locale.toLanguageTag()
        val reviewText = reviews.orEmpty().map { it.text }.filterNotNull().filter(String::isNotBlank)
            .ifEmpty { listOfNotNull(place.featuredReview?.takeIf(String::isNotBlank)) }.distinct().take(20)
        val uri = LocalUriHandler.current
        fun generate(review: Boolean) {
            if (loading != null) return
            loading = if (review) "reviews" else "context"
            scope.launch {
                error = null
                try {
                    if (review) {
                        reviewSummary = session.snippet(language, Triple(place.id, "review", reviewText)) {
                            MapAssistant.summarize(it, reviewText, language)
                        }
                        summarizedCount = reviewText.size
                    } else {
                        context = session.snippet(language, place.id to "context") { profile ->
                            val article = PlaceReference.find(place, language)
                            val facts = mapOf("name" to place.name, "category" to place.category, "address" to place.address,
                                "description" to place.editorialSummary, "rating" to place.rating,
                                "amenities" to place.about.take(10).map { it.title to it.items.take(10) }.toMap(),
                                "Wikipedia" to article?.extract)
                            listOfNotNull(MapAssistant.context(profile, facts, language), article?.url)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = assistantError(e)
                } finally {
                    loading = null
                }
            }
        }
        Surface(color = interfaceSurface, shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, null, tint = interfaceAccentText)
                    Spacer(Modifier.width(8.dp))
                    Text(kt("Explore with AI", "Prozkoumat s AI"), Modifier.weight(1f), color = primaryText,
                        fontWeight = FontWeight.SemiBold)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (reviewText.isNotEmpty()) AssistChip({ generate(true) },
                        { Text(kt("Summarize reviews", "Shrnout recenze")) }, enabled = loading == null)
                    AssistChip({ generate(false) }, { Text(kt("About this place", "O místě a okolí")) }, enabled = loading == null)
                }
                if (loading != null) LinearProgressIndicator(Modifier.fillMaxWidth())
                val labels = listOf(kt("Pros", "Plusy"), kt("Watch out", "Na co pozor"), kt("Tip", "Tip"))
                if (reviewSummary.isNotEmpty()) {
                    Surface(color = interfaceGround, shape = MaterialTheme.shapes.medium) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            reviewSummary.forEachIndexed { index, text ->
                                Column {
                                    Text(labels[index], color = interfaceAccentText, style = MaterialTheme.typography.labelLarge)
                                    Text(text, color = primaryText, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            Text(kt("Based on $summarizedCount Google reviews available to Kite.",
                                "Podle dostupných recenzí z Googlu ($summarizedCount)."),
                                color = secondaryText, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                context.firstOrNull()?.let { Text(it, color = primaryText, style = MaterialTheme.typography.bodyMedium) }
                context.getOrNull(1)?.let { url -> TextButton({ uri.openUri(url) }) { Text("Wikipedia") } }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

private fun voiceUnavailable() = kt("Voice input is unavailable on this device.", "V zařízení není dostupné hlasové zadávání.")

internal fun assistantError(error: Exception): String = when ((error as? MapAssistant.ProviderError)?.status) {
    401, 403 -> kt("The provider rejected the key or model access.", "Poskytovatel odmítl klíč nebo přístup k modelu.")
    404 -> kt("Check the server URL and model ID.", "Zkontrolujte adresu serveru a ID modelu.")
    429 -> kt("The provider's request limit was reached.", "Byl dosažen limit požadavků poskytovatele.")
    else -> kt("The assistant did not return a usable answer. Please try again.", "Asistent nevrátil použitelnou odpověď. Zkuste to znovu.")
}

@Composable
internal fun DetourChoices(limit: Int?, onSelect: (Int?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(limit != null, { expanded = true }, {
            Text(limit?.let { "+$it min" } ?: kt("Any", "Bez limitu"))
        })
        DropdownMenu(expanded, { expanded = false }) {
            (listOf<Int?>(null, 3, 5, 10, 15, 30) + listOfNotNull(limit)).distinct().forEach { minutes ->
                DropdownMenuItem(text = { Text(minutes?.let { "+$it min" } ?: kt("Any detour", "Bez limitu zajížďky")) },
                    onClick = { expanded = false; onSelect(minutes) })
            }
        }
    }
}

@Composable
internal fun AlongRouteAssistant(initial: String, limit: Int?, onDismiss: () -> Unit, onSubmit: (String) -> Unit) {
    var words by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    fun submit(input: String) {
        if (input.isNotBlank() && AssistantSettings.session != null) onSubmit(input)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = interfaceSheet,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(kt("AI along your route", "AI po cestě"), color = primaryText, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AssistantIntro(Icons.Filled.Route, kt("Find a stop", "Najděte zastávku"),
                    kt("Try a café or restroom within a five-minute detour.",
                        "Třeba kavárnu nebo WC se zajížďkou do pěti minut."))
                AssistantInput(words, { words = it }, kt("What to find", "Co hledat"), ::submit, { error = voiceUnavailable() })
                if (limit != null) Text(kt("Current detour limit: +$limit min", "Nastavený limit zajížďky: +$limit min"))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { Button({ submit(words) }, enabled = words.isNotBlank()) { Text(kt("Find stops", "Najít zastávky")) } },
        dismissButton = { TextButton(onDismiss) { Text(kt("Cancel", "Zrušit")) } },
    )
}
