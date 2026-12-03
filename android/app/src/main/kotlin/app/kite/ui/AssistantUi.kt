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
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
    val original = remember(provider) { AssistantSettings.profile(provider) }
    var model by remember(provider) { mutableStateOf(original.model) }
    var baseUrl by remember(provider) { mutableStateOf(original.baseUrl) }
    var secret by remember(provider) { mutableStateOf(original.key) }
    var running by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val draft = AiProfile(provider, model.trim(), secret.trim(), baseUrl.trim())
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
            AiProvider.entries.forEach { option ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(provider == option, { provider = option; message = null }, enabled = !running)
                    Text(option.label, color = primaryText)
                }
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
    fun submit(input: String) {
        val request = input.trim()
        if (request.isEmpty() || job?.isActive == true) return
        keyboard?.hide()
        error = null
        results = null
        loading = true
        val location = model.viewport
        val source = if (AppSettings.noGoogle) SearchSource.OSM else AppSettings.searchSource
        val language = AppSettings.language.locale.toLanguageTag()
        job = scope.launch {
            try {
                results = session.run { profile ->
                    val intent = MapAssistant.parse(profile, request, language)
                    val candidates = coroutineScope {
                        intent.terms.map { term -> async {
                            val radius = location.second?.coerceIn(2_000.0, 25_000.0) ?: 12_000.0
                            val osm = if (source != SearchSource.GOOGLE)
                                async { OpenPlaceSearch.search(term, location.first, radius) } else null
                            val general = if (source != SearchSource.OSM)
                                PlaceSearch.search(term, location.first, radius).places else emptyList()
                            OutdoorData.combine(general, osm?.await().orEmpty())
                                .filter { it.location.distanceTo(location.first) <= radius }
                                .take(14)
                        } }.awaitAll().flatten().let { found -> OutdoorData.combine(found, emptyList()) }.take(24)
                    }
                    val ranked = try {
                        MapAssistant.rank(profile, request, language, candidates)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                    if (ranked.isEmpty()) candidates.take(10).map { NearbyMatch(it, null) }
                    else ranked.map { NearbyMatch(candidates[it.index], it.reason.takeIf(String::isNotBlank)) }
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
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, localizeLabel("Back")) }
            Text(kt("Smart place search", "Chytré hledání míst"), color = primaryText,
                style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            AssistantOffButton()
        }
        AssistantInput(words, { words = it }, kt("Where would you like to go?", "Co chcete v okolí najít?"),
            submit = ::submit, voiceFailure = { error = voiceUnavailable() })
        Button({ submit(words) }, enabled = words.isNotBlank() && !loading) { Text(kt("Ask AI", "Zeptat se AI")) }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        results?.let { matches ->
            if (matches.isEmpty()) Text(kt("No matching places in this area.", "V této oblasti se nenašla odpovídající místa."), color = secondaryText)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(matches, key = { it.place.id }) { match ->
                    Surface(color = interfaceSurface, shape = MaterialTheme.shapes.large) {
                        Column {
                            PlaceResultSummary(match.place, here = model.userLatLng, onOpen = { onPlace(match.place) }) {}
                            match.reason?.let { Text(it, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), color = secondaryText) }
                        }
                    }
                }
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
internal fun AssistantOffButton() {
    IconButton({ AssistantSettings.changeEnabled(false) }) {
        Icon(Icons.Filled.PowerSettingsNew, kt("Turn off all AI features", "Vypnout všechny AI funkce"), tint = interfaceAccentText)
    }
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
                    AssistantOffButton()
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (reviewText.isNotEmpty()) AssistChip({ generate(true) },
                        { Text(kt("Summarize reviews", "Shrnout recenze")) }, enabled = loading == null)
                    AssistChip({ generate(false) }, { Text(kt("About this place", "O místě a okolí")) }, enabled = loading == null)
                }
                if (loading != null) LinearProgressIndicator(Modifier.fillMaxWidth())
                val labels = listOf(kt("Pros", "Plusy"), kt("Watch out", "Na co pozor"), kt("Tip", "Tip"))
                reviewSummary.forEachIndexed { index, text ->
                    Text("• ${labels[index]}  ${text}", color = primaryText, style = MaterialTheme.typography.bodyMedium)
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
        title = { Text(kt("Ask AI along the route", "Zeptat se AI po cestě")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(kt("For example, find a good café or restroom within a 5-minute detour.",
                    "Třeba dobrá kavárna nebo WC s maximálně pětiminutovou zajížďkou."))
                AssistantInput(words, { words = it }, kt("What to find", "Co hledat"), ::submit, { error = voiceUnavailable() })
                if (limit != null) Text(kt("Current detour limit: +$limit min", "Nastavený limit zajížďky: +$limit min"))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton({ submit(words) }, enabled = words.isNotBlank()) { Text(kt("Find stops", "Najít zastávky")) } },
        dismissButton = { TextButton(onDismiss) { Text(kt("Cancel", "Zrušit")) } },
    )
}
