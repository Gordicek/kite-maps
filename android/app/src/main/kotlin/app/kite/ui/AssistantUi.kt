@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DirectionsTransit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.QuestionAnswer
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Streetview
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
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
    var chooseModel by remember(provider) { mutableStateOf(false) }
    var showCapabilities by remember { mutableStateOf(false) }
    var testingVoice by remember { mutableStateOf(false) }
    val draft = AiProfile(provider, model.trim(), secret.trim(), baseUrl.trim())
    LaunchedEffect(Unit) { Voice.warmUp() }
    AssistantIntro(Icons.Filled.AutoAwesome, kt("AI in Kite", "AI v Kite"),
        kt("Talk or type to navigate, check traffic, weather, transit, Street View, and plan trips.",
            "Mluvte nebo pište pro navigaci, kontrolu trasy, počasí, MHD, Street View i plánování výletů."))

    // Sleek AI Capabilities Showcase Card
    Surface(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        shape = RoundedCornerShape(22.dp),
        color = interfaceSurface,
        border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.24f)),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.AutoAwesome, null, tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        kt("What Kite AI can do", "Co všechno Kite AI umí"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = primaryText,
                    )
                    Text(
                        kt("Voice & text commands while driving or browsing", "Hlasové i textové příkazy za jízdy i bez navigace"),
                        style = MaterialTheme.typography.bodySmall,
                        color = secondaryText,
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    kt("Navigation & Shortcuts", "Navigace a zkratky"),
                    kt("Waze & Faster routes", "Waze a lepší trasy"),
                    kt("Route weather (+1h)", "Počasí na trase (+1 h)"),
                    kt("Live MHD & Platforms", "MHD, nástupiště a zpoždění"),
                    kt("Street View", "Street View"),
                    kt("Cheapest fuel", "Nejlevnější palivo"),
                ).forEach { tag ->
                    Surface(
                        shape = CircleShape,
                        color = interfaceAccent.copy(alpha = 0.11f),
                    ) {
                        Text(
                            tag,
                            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = interfaceAccentText,
                        )
                    }
                }
            }
            FilledTonalButton(
                onClick = { showCapabilities = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(kt("Explore all AI capabilities & examples", "Zobrazit všechny schopnosti a příklady"), fontWeight = FontWeight.SemiBold)
            }
        }
    }
    if (showCapabilities) {
        AiCapabilitiesDialog(onClose = { showCapabilities = false })
    }

    SettingsGroup(kt("Features", "Funkce")) {
        ListItem(
            headlineContent = { Text(kt("Enable AI", "Zapnout AI"), color = primaryText) },
            supportingContent = { Text(kt("Smart search, route stops, voice co-pilot and summaries", "Chytré hledání, zastávky po cestě, hlasová AI a shrnutí"), color = secondaryText) },
            trailingContent = { Switch(AssistantSettings.enabled, AssistantSettings::changeEnabled) },
            colors = ListItemDefaults.colors(containerColor = interfaceSurface),
        )
        ListItem(
            headlineContent = { Text(kt("Allow typing in Voice AI", "Psaní zpráv v hlasové AI"), color = primaryText) },
            supportingContent = { Text(kt("Show a keyboard button next to the mic so you can type quietly anywhere", "Zobrazit tlačítko klávesnice vedle mikrofonu pro tiché psaní kdekoliv"), color = secondaryText) },
            trailingContent = { Switch(AppSettings.voiceAiTextInput, { AppSettings.voiceAiTextInput = it }) },
            colors = ListItemDefaults.colors(containerColor = interfaceSurface),
        )
        if (AppSettings.voiceAiTextInput) {
            ListItem(
                headlineContent = { Text(kt("Silent replies when typing", "Tiché odpovědi při psaní"), color = primaryText) },
                supportingContent = { Text(kt("Show text reply without speaking aloud when you type a message", "Zobrazit textovou odpověď bez hlasitého předčítání, když zprávu napíšete"), color = secondaryText) },
                trailingContent = { Switch(AppSettings.voiceAiSilentTypedReplies, { AppSettings.voiceAiSilentTypedReplies = it }) },
                colors = ListItemDefaults.colors(containerColor = interfaceSurface),
            )
        }
    }

    SettingsGroup(kt("AI voice", "Hlas AI asistenta")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.RecordVoiceOver, null, Modifier.size(19.dp), tint = interfaceAccentText)
                Text(
                    kt("Choose how Kite Voice AI sounds", "Vyberte si, jak má hlasová AI znít"),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = primaryText,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = AppSettings.aiVoiceEngine == AiVoiceEngine.SYSTEM_NEURAL,
                    onClick = { AppSettings.aiVoiceEngine = AiVoiceEngine.SYSTEM_NEURAL },
                    label = { Text(kt("Google / System Neural", "Systémový / Google Neural")) },
                )
                FilterChip(
                    selected = AppSettings.aiVoiceEngine == AiVoiceEngine.CLOUD_NEURAL,
                    onClick = { AppSettings.aiVoiceEngine = AiVoiceEngine.CLOUD_NEURAL },
                    label = { Text(kt("AI Neural voice (Human)", "AI Neural hlas (lidský)")) },
                )
            }
            if (AppSettings.aiVoiceEngine == AiVoiceEngine.SYSTEM_NEURAL) {
                val langKey = if (czechUi) "cs" else "en"
                val voices = remember(langKey, Voice.missing) { Voice.availableVoices(langKey) }
                val currentVoiceId = if (czechUi) AppSettings.aiSystemVoiceCs else AppSettings.aiSystemVoiceEn
                var showVoicePicker by remember { mutableStateOf(false) }
                val currentVoiceLabel = voices.firstOrNull { it.id == currentVoiceId }?.label
                    ?: kt("Automatic (best neural voice)", "Automaticky (nejlepší neural hlas)")
                OutlinedButton(
                    onClick = { showVoicePicker = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(currentVoiceLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (showVoicePicker) {
                    Dialog(onDismissRequest = { showVoicePicker = false }) {
                        Surface(shape = RoundedCornerShape(24.dp), color = interfaceSheet) {
                            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(kt("Choose TTS voice", "Vybrat hlas"), style = MaterialTheme.typography.titleLarge, color = primaryText)
                                LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    item {
                                        TextButton(
                                            onClick = {
                                                if (czechUi) AppSettings.aiSystemVoiceCs = "" else AppSettings.aiSystemVoiceEn = ""
                                                showVoicePicker = false
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(
                                                kt("Automatic (best neural voice)", "Automaticky (nejlepší neural hlas)"),
                                                modifier = Modifier.fillMaxWidth(),
                                                color = if (currentVoiceId.isBlank()) interfaceAccentText else primaryText,
                                                fontWeight = if (currentVoiceId.isBlank()) FontWeight.Bold else FontWeight.Normal,
                                            )
                                        }
                                    }
                                    items(voices, key = VoiceOption::id) { option ->
                                        TextButton(
                                            onClick = {
                                                if (czechUi) AppSettings.aiSystemVoiceCs = option.id else AppSettings.aiSystemVoiceEn = option.id
                                                showVoicePicker = false
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Column(Modifier.fillMaxWidth()) {
                                                Text(
                                                    option.label,
                                                    color = if (option.id == currentVoiceId) interfaceAccentText else primaryText,
                                                    fontWeight = if (option.id == currentVoiceId) FontWeight.Bold else FontWeight.Normal,
                                                )
                                                Text(option.id, color = secondaryText, style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                                TextButton({ showVoicePicker = false }, Modifier.align(Alignment.End)) {
                                    Text(kt("Close", "Zavřít"))
                                }
                            }
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(kt("Speech speed", "Rychlost řeči"), style = MaterialTheme.typography.bodySmall, color = secondaryText)
                        Text("${String.format(java.util.Locale.US, "%.2f", AppSettings.aiVoiceRate)}×", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = primaryText)
                    }
                    Slider(
                        value = AppSettings.aiVoiceRate,
                        onValueChange = { AppSettings.aiVoiceRate = it },
                        valueRange = 0.80f..1.30f,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(kt("Voice pitch", "Výška hlasu"), style = MaterialTheme.typography.bodySmall, color = secondaryText)
                        Text("${String.format(java.util.Locale.US, "%.2f", AppSettings.aiVoicePitch)}×", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = primaryText)
                    }
                    Slider(
                        value = AppSettings.aiVoicePitch,
                        onValueChange = { AppSettings.aiVoicePitch = it },
                        valueRange = 0.85f..1.15f,
                    )
                }
            } else {
                val cloudVoices = if (provider == AiProvider.COMPATIBLE) {
                    listOf("nova", "coral", "alloy", "onyx", "shimmer", "sage")
                } else {
                    listOf("Aoede", "Kore", "Puck", "Zephyr", "Charon", "Fenrir", "Leda")
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    cloudVoices.forEach { vName ->
                        FilterChip(
                            selected = AppSettings.aiCloudVoiceName.equals(vName, ignoreCase = true),
                            onClick = { AppSettings.aiCloudVoiceName = vName },
                            label = { Text(vName) },
                        )
                    }
                }
                Text(
                    kt("Uses your saved Gemini or OpenAI API key for ultra-natural speech. Automatically falls back to the system voice if offline.",
                        "Používá tvůj uložený Gemini nebo OpenAI klíč pro maximálně lidský hlas. Bez internetu se automaticky přepne na systémový hlas."),
                    style = MaterialTheme.typography.bodySmall,
                    color = secondaryText,
                )
                if (provider == AiProvider.OPENROUTER) {
                    Text(
                        kt("OpenRouter doesn't support cloud TTS voice synthesis — switch to Gemini API or OpenAI (or a custom /audio/speech server) to use this voice.",
                            "OpenRouter nepodporuje syntézu cloudového hlasu — přepni na Gemini API nebo OpenAI (nebo vlastní server s /audio/speech), aby tento hlas fungoval."),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFB45309),
                    )
                }
            }
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        testingVoice = true
                        try {
                            val sample = kt(
                                "Hi! I'm Kite AI. Traffic ahead looks clear and your route is ready.",
                                "Ahoj! Jsem Kite AI. Cesta před tebou je volná a můžeme vyrazit.",
                            )
                            val sampleLang = if (czechUi) "cs-CZ" else "en-US"
                            Voice.sayAndWait(sample, urgent = true, languageTag = sampleLang,
                                aiProfile = draft.takeIf { it.valid } ?: original.takeIf { it.valid })
                        } finally {
                            testingVoice = false
                        }
                    }
                },
                enabled = !testingVoice,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.VolumeUp, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (testingVoice) kt("Playing sample…", "Přehrávám ukázku…") else kt("Test voice", "Vyzkoušet hlas"), fontWeight = FontWeight.SemiBold)
            }
            if (AppSettings.aiVoiceEngine == AiVoiceEngine.CLOUD_NEURAL) {
                val ttsError = Voice.lastCloudTtsError
                val ttsUsed = Voice.lastCloudTtsUsed
                if (ttsError != null) {
                    Text(
                        kt("Cloud Neural voice issue: ", "Problém s AI Neural hlasem: ") + ttsError,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFB45309),
                    )
                } else if (ttsUsed) {
                    Text(
                        kt("Cloud Neural voice active", "AI Neural hlas aktivní"),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF15803D),
                    )
                }
            }
        }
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
            OutlinedButton({ chooseModel = true }, Modifier.fillMaxWidth(), enabled = !running && draft.canListModels) {
                Text(kt("Choose from available models", "Vybrat z dostupných modelů"))
            }
            if (chooseModel) {
                AssistantModelPicker(draft, onClose = { chooseModel = false }) { selected ->
                    model = selected.id
                    message = null
                    chooseModel = false
                }
            }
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
private fun AiCapabilitiesDialog(onClose: () -> Unit) {
    val groups = listOf(
        Triple(
            Icons.Filled.Navigation,
            kt("Navigation, Shortcuts & Place Preview", "Navigace, zkratky a náhled místa"),
            listOf(
                kt("“Take me home” / “Navigate to work”", "„Naviguj mě domů“ / „Jeď do práce“"),
                kt("“Show me Karlštejn” (works during nav without losing your route!)", "„Ukaž mi Karlštejn“ (funguje i během navigace bez ztráty trasy!)"),
                kt("“Resume navigation” / “Add as a stop”", "„Pokračuj v navigaci“ / „Přidej jako zastávku“"),
            ),
        ),
        Triple(
            Icons.Filled.Traffic,
            kt("Waze Reports & Faster Routes", "Waze hlášení a rychlejší trasy"),
            listOf(
                kt("“Check what's ahead on my route”", "„Zkontroluj, co je na cestě přede mnou“"),
                kt("“Is there a faster route right now?” → “Yes, switch”", "„Není teď rychlejší trasa?“ → „Ano, přepni“"),
            ),
        ),
        Triple(
            Icons.Filled.Cloud,
            kt("Route & Future Departure Weather", "Počasí na trase i při pozdějším odjezdu"),
            listOf(
                kt("“What's the weather along my route?”", "„Jaké bude počasí po trase?“"),
                kt("“What will the weather be if I leave in 1 hour?”", "„Jaké bude počasí, když vyjedu za hodinu?“"),
            ),
        ),
        Triple(
            Icons.Filled.DirectionsTransit,
            kt("Live Public Transport (MHD)", "Veřejná doprava (MHD) v reálném čase"),
            listOf(
                kt("“Show me the nearest stop to get home”", "„Ukaž mi nejbližší zastávku, ze které se dostanu domů“"),
                kt("“Which platform does it leave from? Is it delayed?”", "„Z jakého nástupiště to jede? Nemá zpoždění?“"),
                kt("“How long until I get off?” / “Next buses nearby”", "„Za jak dlouho budu vystupovat?“ / „Nejbližší odjezdy v okolí“"),
            ),
        ),
        Triple(
            Icons.Filled.Streetview,
            kt("Street View & Cheapest Fuel", "Street View a nejlevnější palivo"),
            listOf(
                kt("“Open Street View here” / “Show Prague Castle in Street View”", "„Zapni Street View“ / „Ukaž tohle místo ve Street View“"),
                kt("“Where's the cheapest fuel along my route?”", "„Kde je po cestě nejlevnější benzín nebo nafta?“"),
            ),
        ),
        Triple(
            Icons.Filled.Route,
            kt("Trips, Parking & Hands-free Controls", "Výlety, parkování a rychlé ovládání"),
            listOf(
                kt("“Plan a 3-hour trip around Olomouc with a viewpoint”", "„Naplánuj 3hodinový výlet kolem Olomouce s vyhlídkou“"),
                kt("“Remember where I parked” / “Mute navigation” / “Night map”", "„Zapamatuj si kde parkuji“ / „Ztlum navigaci“ / „Noční mapa“"),
            ),
        ),
    )
    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(26.dp), color = interfaceSheet) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 580.dp).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.AutoAwesome, null, tint = interfaceAccentText, modifier = Modifier.size(22.dp))
                    Text(
                        kt("What Kite AI can do", "Co všechno Kite AI umí"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = primaryText,
                    )
                }
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    groups.forEach { (icon, title, examples) ->
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = interfaceSurface,
                            border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.14f)),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(icon, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = primaryText)
                                }
                                examples.forEach { ex ->
                                    Text("• $ex", style = MaterialTheme.typography.bodySmall, color = secondaryText)
                                }
                            }
                        }
                    }
                }
                Button(onClick = onClose, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Text(kt("Got it", "Rozumím"), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun AssistantModelPicker(profile: AiProfile, onClose: () -> Unit, onPick: (AssistantModel) -> Unit) {
    var models by remember { mutableStateOf<List<AssistantModel>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    LaunchedEffect(refresh) {
        models = null
        error = null
        try {
            models = MapAssistant.models(profile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = if ((e as? MapAssistant.ProviderError)?.status == 404)
                kt("This server does not publish a model list.", "Tento server neposkytuje seznam modelů.") else assistantError(e)
        }
    }
    Dialog(onDismissRequest = onClose) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = interfaceSheet) {
            Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(kt("Available models", "Dostupné modely"), style = MaterialTheme.typography.titleLarge, color = primaryText)
                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(kt("Search models", "Hledat model")) })
                val rows = models
                when {
                    error != null -> {
                        Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                        TextButton({ refresh++ }) { Text(kt("Try again", "Zkusit znovu")) }
                    }
                    rows == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    else -> {
                        val filtered = remember(rows, search) {
                            rows.filter { it.label.contains(search.trim(), true) || it.id.contains(search.trim(), true) }
                        }
                        if (filtered.isEmpty()) Text(kt("No matching models.", "Žádné odpovídající modely."), color = secondaryText)
                        else LazyColumn(Modifier.weight(1f, fill = false)) {
                            items(filtered, key = AssistantModel::id) { item ->
                                TextButton({ onPick(item) }, Modifier.fillMaxWidth()) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(item.label, color = primaryText)
                                        if (item.id != item.label) Text(item.id, color = secondaryText, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
                TextButton(onClose, Modifier.align(Alignment.End)) { Text(kt("Close", "Zavřít")) }
            }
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
    onBack: () -> Unit, onPlace: (Place) -> Unit, onOuting: (SavedPlan) -> Unit,
    onOpenOutingSheet: ((String) -> Unit)? = null,
) {
    var words by remember { mutableStateOf(initial) }
    var outing by remember { mutableStateOf(false) }
    if (outing) {
        AssistantOutingScreen(model, session, words, { outing = false }, onOuting)
        return
    }
    var results by remember { mutableStateOf<List<NearbyMatch>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var loading by remember { mutableStateOf(false) }
    var ranking by remember { mutableStateOf(false) }
    var expandedSearch by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    fun submit(input: String, widen: Boolean = false) {
        val request = input.trim()
        if (request.isEmpty() || job?.isActive == true) return
        keyboard?.hide()
        focus.clearFocus()
        error = null
        if (!widen) results = null
        expandedSearch = widen
        loading = true
        ranking = false
        val viewport = model.viewport
        val center = model.userLatLng ?: viewport.first
        val source = if (AppSettings.noGoogle) SearchSource.OSM else AppSettings.searchSource
        val language = AppSettings.language.locale.toLanguageTag()
        job = scope.launch {
            try {
                session.run { profile ->
                    val intent = MapAssistant.quickQuery(request, language) ?: MapAssistant.parse(profile, request, language)
                    val baseRadius = (viewport.second ?: 16_000.0).coerceIn(12_000.0, 25_000.0)
                    val radius = if (widen) (baseRadius * 2.2).coerceAtMost(50_000.0) else baseRadius
                    val candidates = nearbyAssistantPlaces(intent, source, center, radius) { batch ->
                        results = batch.take(12).map { NearbyMatch(it, null) }
                    }
                    ranking = true
                    val ranked = if (candidates.isEmpty()) emptyList() else try {
                        withTimeoutOrNull(9_000) { MapAssistant.rank(profile, request, language, candidates) }.orEmpty()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    } finally {
                        ranking = false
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
                ranking = false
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
        LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().imePadding(), state = list,
            verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 84.dp)) {
            item("query") {
                Surface(color = interfaceSurface, shape = MaterialTheme.shapes.extraLarge) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        AssistantInput(words, { words = it }, kt("What are you looking for?", "Co hledáte v okolí?"),
                            submit = { submit(it) }, voiceFailure = { error = voiceUnavailable() })
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ submit(words) }, Modifier.weight(1f), enabled = words.isNotBlank() && !loading) {
                                Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(kt("Find places", "Najít místa"))
                            }
                            OutlinedButton({
                                if (onOpenOutingSheet != null) onOpenOutingSheet(words) else outing = true
                            }, enabled = !loading) {
                                Icon(Icons.Filled.Route, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(kt("Day trip", "Výlet"))
                            }
                        }
                        if (loading) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(
                                if (ranking) kt("AI is evaluating the best matches…", "AI vyhodnocuje nejlepší shody…")
                                else kt("Searching real places nearby…", "Hledám reálná místa v okolí…"),
                                color = secondaryText,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
            val matches = results
            if (matches == null && !loading && error == null) item("example") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistantIntro(Icons.Filled.AutoAwesome, kt("Ask naturally", "Zeptejte se přirozeně"),
                        kt("Describe vibe, price, parking or opening hours — AI ranks real places with concrete reasons.",
                            "Popište atmosféru, cenu, parkování nebo otevírací dobu — AI seřadí reálná místa s konkrétním důvodem."))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            kt("Quiet cafe with parking", "Klidná kavárna s parkováním"),
                            kt("Good restaurant open now", "Dobrá restaurace otevřená teď"),
                            kt("Nearest Shell fuel station", "Nejbližší benzínka Shell"),
                        ).forEach { prompt ->
                            SuggestionChip(
                                onClick = { words = prompt; submit(prompt) },
                                label = { Text(prompt) },
                            )
                        }
                    }
                }
            }
            if (matches != null && matches.size < 4 && !loading && !expandedSearch) item("expand") {
                OutlinedButton(
                    onClick = { submit(words, widen = true) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(kt("Expand search area", "Rozšířit oblast hledání"))
                }
            }
            if (matches?.isEmpty() == true) item("empty") {
                Text(kt("No matching places in this area.", "V této oblasti se nenašla odpovídající místa."),
                    Modifier.padding(12.dp), color = secondaryText)
            }
            items(matches.orEmpty(), key = { "ai:${it.place.id}" }) { match ->
                Surface(color = interfaceSurface, shape = MaterialTheme.shapes.large) {
                    Column {
                        PlaceResultSummary(match.place, onOpen = { onPlace(match.place) }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp), tint = interfaceAccentText)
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
        singleLine = false,
        minLines = 1,
        maxLines = 4,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit(value) }),
        trailingIcon = { IconButton(dictate) { Icon(Icons.Filled.Mic, kt("Ask by voice", "Zeptat se hlasem")) } })
}

@Composable
internal fun InlineSearchAiPanel(
    model: AppModel,
    session: AssistantSession,
    query: String,
    submitNonce: Int,
    onQueryChange: (String) -> Unit,
    onPlace: (Place) -> Unit,
    onOpenOutingSheet: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var results by remember { mutableStateOf<List<NearbyMatch>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var loading by remember { mutableStateOf(false) }
    var ranking by remember { mutableStateOf(false) }
    var expandedSearch by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val list = androidx.compose.foundation.lazy.rememberLazyListState()

    fun submit(input: String, widen: Boolean = false) {
        val request = input.trim()
        if (request.isEmpty() || job?.isActive == true) return
        keyboard?.hide()
        focus.clearFocus()
        error = null
        if (!widen) results = null
        expandedSearch = widen
        loading = true
        ranking = false
        val viewport = model.viewport
        val center = model.userLatLng ?: viewport.first
        val source = if (AppSettings.noGoogle) SearchSource.OSM else AppSettings.searchSource
        val language = AppSettings.language.locale.toLanguageTag()
        job = scope.launch {
            try {
                session.run { profile ->
                    val intent = MapAssistant.quickQuery(request, language) ?: MapAssistant.parse(profile, request, language)
                    val baseRadius = (viewport.second ?: 16_000.0).coerceIn(12_000.0, 25_000.0)
                    val radius = if (widen) (baseRadius * 2.2).coerceAtMost(50_000.0) else baseRadius
                    val candidates = nearbyAssistantPlaces(intent, source, center, radius) { batch ->
                        results = batch.take(12).map { NearbyMatch(it, null) }
                    }
                    ranking = true
                    val ranked = if (candidates.isEmpty()) emptyList() else try {
                        withTimeoutOrNull(9_000) { MapAssistant.rank(profile, request, language, candidates) }.orEmpty()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    } finally {
                        ranking = false
                    }
                    val byId = ranked.associate { candidates[it.index].id to it.reason.takeIf(String::isNotBlank) }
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
                ranking = false
            }
        }
    }

    LaunchedEffect(submitNonce) {
        if (submitNonce > 0 && query.isNotBlank()) submit(query)
    }

    val activeOuting = model.lastOutingPlan
    LazyColumn(
        modifier = modifier.fillMaxWidth().navigationBarsPadding(),
        state = list,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 84.dp),
    ) {
        item("ai-actions") {
            Surface(
                color = interfaceSurface,
                shape = RoundedCornerShape(24.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.22f)),
            ) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp), tint = interfaceAccentText)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                kt("AI mode active", "AI režim aktivní"),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = primaryText,
                            )
                            Text(
                                kt("Find smart places or build a full day trip on the map", "Najdi chytrá místa nebo naplánuj celý výlet do mapy"),
                                fontSize = 12.sp,
                                color = secondaryText,
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { submit(query) },
                            modifier = Modifier.weight(1f).height(44.dp),
                            enabled = query.isNotBlank() && !loading,
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(kt("Find places", "Najít místa"), fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = { onOpenOutingSheet(query) },
                            modifier = Modifier.weight(1f).height(44.dp),
                            enabled = !loading,
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Filled.Route, null, Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(kt("Plan day trip", "Naplánovat výlet"), fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                    if (loading) {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
                            Text(
                                if (ranking) kt("AI is ranking the best matches…", "AI vyhodnocuje nejlepší shody…")
                                else kt("Searching real places nearby…", "Hledám reálná místa v okolí…"),
                                color = secondaryText,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        if (activeOuting != null) {
            item("active-outing") {
                Surface(
                    onClick = { onOpenOutingSheet("") },
                    color = interfaceAccent.copy(alpha = 0.11f),
                    shape = RoundedCornerShape(22.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.34f)),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier.size(38.dp).clip(CircleShape).background(interfaceAccent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Route, null, Modifier.size(20.dp), tint = interfaceOnAccent)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                kt("Your AI trip", "Tvůj AI výlet"),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = interfaceAccentText,
                            )
                            Text(
                                activeOuting.draft.title,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                kt("${activeOuting.visits.size} stops · ${Fmt.distance(activeOuting.distance)} · Tap to edit", "${activeOuting.visits.size} zastávek · ${Fmt.distance(activeOuting.distance)} · Klepnutím upravíš"),
                                fontSize = 12.sp,
                                color = secondaryText,
                                maxLines = 1,
                            )
                        }
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp), tint = interfaceAccentText)
                    }
                }
            }
        }

        val matches = results
        if (matches == null && !loading && error == null) {
            item("ai-ideas") {
                Surface(
                    color = interfaceSurface,
                    shape = RoundedCornerShape(22.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, secondaryText.copy(alpha = 0.10f)),
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(
                            kt("Try asking AI", "Zkus se zeptat AI"),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = secondaryText,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                kt("Quiet cafe with parking", "Klidná kavárna s parkováním") to false,
                                kt("Great restaurant open now", "Dobrá restaurace otevřená teď") to false,
                                kt("Nearest Shell fuel station", "Nejbližší benzínka Shell") to false,
                                kt("3h trip: sights, coffee & view", "3h výlet: památky, káva a vyhlídka") to true,
                            ).forEach { (prompt, isTrip) ->
                                Surface(
                                    onClick = {
                                        onQueryChange(prompt)
                                        if (isTrip) onOpenOutingSheet(prompt) else submit(prompt)
                                    },
                                    shape = CircleShape,
                                    color = interfaceGround,
                                    border = androidx.compose.foundation.BorderStroke(1.dp, secondaryText.copy(alpha = 0.16f)),
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            if (isTrip) Icons.Filled.Route else Icons.Filled.AutoAwesome,
                                            null,
                                            Modifier.size(14.dp),
                                            tint = interfaceAccentText,
                                        )
                                        Text(prompt, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (matches != null && matches.size < 4 && !loading && !expandedSearch) {
            item("expand") {
                FilledTonalButton(
                    onClick = { submit(query, widen = true) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = CircleShape,
                ) {
                    Text(kt("Expand search area", "Rozšířit oblast hledání"), fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (matches?.isEmpty() == true) {
            item("empty") {
                Surface(color = interfaceSurface, shape = RoundedCornerShape(20.dp)) {
                    Text(
                        kt("No matching places in this area.", "V této oblasti se nenašla odpovídající místa."),
                        Modifier.fillMaxWidth().padding(14.dp),
                        color = secondaryText,
                    )
                }
            }
        }
        items(matches.orEmpty(), key = { "ai-inline:${it.place.id}" }) { match ->
            Surface(
                color = interfaceSurface,
                shape = RoundedCornerShape(22.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, secondaryText.copy(alpha = 0.10f)),
            ) {
                Column {
                    PlaceResultSummary(match.place, onOpen = { onPlace(match.place) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp), tint = interfaceAccentText)
                    }
                    match.reason?.let { AssistantResultReason(it) }
                }
            }
        }
    }
}

@Composable
internal fun AssistantChip(onClick: () -> Unit, active: Boolean = false) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (active) interfaceAccent else interfaceAccent.copy(alpha = 0.13f),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (active) interfaceAccent else interfaceAccent.copy(alpha = 0.30f),
        ),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                Icons.Filled.AutoAwesome,
                null,
                Modifier.size(15.dp),
                tint = if (active) interfaceOnAccent else interfaceAccentText,
            )
            Text(
                "AI",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (active) interfaceOnAccent else interfaceAccentText,
            )
        }
    }
}

@Composable
internal fun PlaceAssistantCard(
    model: AppModel,
    place: Place,
    reviews: List<PlaceReview>?,
    nextReviewToken: String? = null,
    onReviewsLoaded: (List<PlaceReview>, String?) -> Unit = { _, _ -> },
) {
    val session = AssistantSettings.session
    key(session, place.id) {
        var loading by remember { mutableStateOf<String?>(null) }
        var loadingLabel by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        var reviewSummary by remember { mutableStateOf(emptyList<String>()) }
        var summarizedCount by remember { mutableIntStateOf(0) }
        var context by remember { mutableStateOf(emptyList<String>()) }
        var showingStory by remember { mutableStateOf(false) }
        var storyLoading by remember { mutableStateOf(false) }
        var story by remember { mutableStateOf<PlaceReference.Article?>(null) }
        var discovery by remember { mutableStateOf<List<PlaceReference.Reference>?>(null) }
        var expandedChapter by remember { mutableStateOf<String?>(null) }
        var showingAsk by remember { mutableStateOf(false) }
        var question by remember { mutableStateOf("") }
        var qaAnswer by remember { mutableStateOf<Pair<String, String>?>(null) }
        val scope = rememberCoroutineScope()
        val language = AppSettings.language.locale.toLanguageTag()
        fun formatReviewTexts(list: List<PlaceReview>): List<String> = list.mapNotNull { r ->
            val t = r.text?.trim()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val stars = r.stars?.let { "${it}★: " }.orEmpty()
            "$stars$t"
        }.ifEmpty { listOfNotNull(place.featuredReview?.takeIf(String::isNotBlank)) }.distinct().take(35)
        val reviewText = formatReviewTexts(reviews.orEmpty())
        val uri = LocalUriHandler.current

        suspend fun ensureDeepReviews(): List<String> {
            val current = reviews.orEmpty()
            val currentTexts = formatReviewTexts(current)
            val fid = place.featureId?.takeUnless { AppSettings.noGoogle }
            if (fid != null && currentTexts.size < 20 && (nextReviewToken != null || current.isEmpty())) {
                loadingLabel = kt("Fetching more reviews for AI…", "Načítám další recenze pro AI…")
                val (expanded, nextTok) = runCatching {
                    app.kite.core.GoogleClient.shared.reviewsForAi(fid, current, nextReviewToken, targetTextCount = 30, maxPages = 3)
                }.getOrElse { e ->
                    if (e is CancellationException) throw e
                    current to nextReviewToken
                }
                if (expanded.size > current.size || nextTok != nextReviewToken) {
                    onReviewsLoaded(expanded, nextTok)
                }
                loadingLabel = null
                return formatReviewTexts(expanded)
            }
            return currentTexts
        }

        suspend fun buildRichFacts(): Pair<Map<String, Any?>, PlaceReference.Article?> {
            val deepReviews = ensureDeepReviews()
            val article = PlaceReference.find(place, language)
            val facts = buildMap<String, Any?> {
                putAll(MapAssistant.richPlaceFact(place))
                if (place.about.isNotEmpty()) {
                    put("amenitiesDetailed", place.about.take(10).associate { it.title to it.items.take(10) })
                }
                if (deepReviews.isNotEmpty()) put("visitorReviews", deepReviews.take(24).map { it.take(450) })
                article?.let { reference ->
                    put("Wikipedia", listOf(reference.extract) + reference.chapters.map { "${it.title}: ${it.excerpt}" })
                }
            }
            return facts to article
        }

        fun loadStory() {
            showingStory = true
            if (storyLoading || discovery != null) return
            storyLoading = true
            scope.launch {
                try {
                    coroutineScope {
                        val article = async { PlaceReference.find(place, language) }
                        val nearby = async {
                            PlaceReference.nearby(place.location, language).takeIf { it.isNotEmpty() }
                                ?: if (language.startsWith("en")) emptyList() else PlaceReference.nearby(place.location, "en")
                        }
                        story = article.await()
                        discovery = nearby.await().filter { it.url != story?.url }.take(5)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    discovery = emptyList()
                } finally {
                    storyLoading = false
                }
            }
        }
        fun generate(review: Boolean) {
            val active = session ?: return
            if (loading != null) return
            loading = if (review) "reviews" else "context"
            loadingLabel = null
            scope.launch {
                error = null
                try {
                    if (review) {
                        val deepReviews = ensureDeepReviews()
                        if (deepReviews.isEmpty()) {
                            error = kt("No written reviews available to summarize.", "Žádné textové recenze k shrnutí.")
                        } else {
                            reviewSummary = active.snippet(language, Triple(place.id, "review", deepReviews)) {
                                MapAssistant.summarize(it, deepReviews, language, place.name, place.category, place.rating, place.reviewCount)
                            }
                            summarizedCount = deepReviews.size
                        }
                    } else {
                        context = active.snippet(language, Triple(place.id, "context", reviewText.size)) { profile ->
                            val (facts, article) = buildRichFacts()
                            listOfNotNull(MapAssistant.context(profile, facts, language), article?.url)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = assistantError(e)
                } finally {
                    loading = null
                    loadingLabel = null
                }
            }
        }
        fun askQuestion(q: String) {
            val active = session ?: return
            val trimmed = q.trim()
            if (trimmed.isEmpty() || loading != null) return
            loading = "ask"
            showingAsk = true
            scope.launch {
                error = null
                try {
                    val answer = active.run { profile ->
                        val (facts, _) = buildRichFacts()
                        MapAssistant.askPlace(profile, facts, trimmed, language)
                    }
                    qaAnswer = trimmed to answer
                    question = ""
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = assistantError(e)
                } finally {
                    loading = null
                }
            }
        }
        Surface(
            color = interfaceSurface,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, secondaryText.copy(alpha = 0.12f)),
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.AutoAwesome, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            kt("Place guide", "Průvodce místem"),
                            color = primaryText,
                            fontSize = KType.subheadline,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (session != null) kt("Story, review summary & Q&A", "Příběh, shrnutí recenzí a otázky")
                            else kt("Story & nearby places", "Příběh a zajímavosti v okolí"),
                            color = secondaryText,
                            fontSize = KType.caption,
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistChip(
                        onClick = { if (showingStory) showingStory = false else loadStory() },
                        label = { Text(kt("Story & nearby", "Příběh a okolí"), fontSize = KType.caption, fontWeight = FontWeight.Medium) },
                        leadingIcon = { Icon(Icons.Filled.MenuBook, null, Modifier.size(16.dp), tint = interfaceAccentText) },
                    )
                    if (session != null) AssistChip(
                        onClick = { generate(false) },
                        label = { Text(kt("AI overview", "AI přehled"), fontSize = KType.caption, fontWeight = FontWeight.Medium) },
                        leadingIcon = { Icon(Icons.Filled.AutoAwesome, null, Modifier.size(16.dp), tint = interfaceAccentText) },
                        enabled = loading == null,
                    )
                    val canSummarizeReviews = reviewText.isNotEmpty() ||
                        (!AppSettings.noGoogle && place.featureId != null && (place.reviewCount ?: 0) > 0)
                    if (session != null && canSummarizeReviews) AssistChip(
                        onClick = { generate(true) },
                        label = { Text(kt("Summarize reviews", "Shrnout recenze"), fontSize = KType.caption, fontWeight = FontWeight.Medium) },
                        leadingIcon = { Icon(Icons.Filled.RateReview, null, Modifier.size(16.dp), tint = interfaceAccentText) },
                        enabled = loading == null,
                    )
                    if (session != null) AssistChip(
                        onClick = { showingAsk = !showingAsk },
                        label = { Text(kt("Ask AI", "Zeptat se AI"), fontSize = KType.caption, fontWeight = FontWeight.Medium) },
                        leadingIcon = { Icon(Icons.Filled.QuestionAnswer, null, Modifier.size(16.dp), tint = interfaceAccentText) },
                        enabled = loading == null,
                    )
                }
                if (loading != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    loadingLabel?.let { Text(it, color = secondaryText, style = MaterialTheme.typography.labelSmall) }
                }
                if (showingAsk && session != null) {
                    Surface(color = interfaceGround, shape = MaterialTheme.shapes.medium) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(
                                    kt("How is parking?", "Jak je to s parkováním?"),
                                    kt("What is best here?", "Co tu nejvíc chválí?"),
                                    kt("Good for families or work?", "Vhodné pro rodinu nebo práci?"),
                                ).forEach { quickQ ->
                                    SuggestionChip(
                                        onClick = { askQuestion(quickQ) },
                                        enabled = loading == null,
                                        label = { Text(quickQ, style = MaterialTheme.typography.labelMedium) },
                                    )
                                }
                            }
                            AssistantInput(
                                value = question,
                                onChange = { question = it },
                                label = kt("Ask anything about this place…", "Zeptejte se na cokoliv o tomto místě…"),
                                submit = ::askQuestion,
                                voiceFailure = { error = voiceUnavailable() },
                            )
                            qaAnswer?.let { (q, ans) ->
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(q, color = interfaceAccentText, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                    Text(ans, color = primaryText, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                if (showingStory) {
                    if (storyLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    story?.let { article ->
                        Text(article.extract, color = primaryText, style = MaterialTheme.typography.bodyMedium)
                        for (chapter in article.chapters) {
                            TextButton({
                                expandedChapter = if (expandedChapter == chapter.title) null else chapter.title
                            }, Modifier.fillMaxWidth()) {
                                Text(chapter.title, Modifier.weight(1f), color = interfaceAccentText)
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(16.dp))
                            }
                            if (expandedChapter == chapter.title) Text(chapter.excerpt,
                                color = primaryText, style = MaterialTheme.typography.bodyMedium)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton({ uri.openUri(article.url) }) { Text("Wikipedia") }
                            if (!model.isGuiding) TextButton({ Voice.say(article.extract.take(750), urgent = true) }) {
                                Text(kt("Read aloud", "Přečíst nahlas"))
                            }
                        }
                    }
                    val nearby = discovery.orEmpty()
                    if (nearby.isNotEmpty()) {
                        Text(kt("Discover nearby", "Objevy v okolí"), color = primaryText, fontWeight = FontWeight.SemiBold)
                        for (reference in nearby) TextButton({
                            model.select(Place("wiki:${reference.language}:${reference.id}", reference.title,
                                reference.location, "wikipedia", wikipediaPageId = reference.id, wikipediaLanguage = reference.language,
                                wikidataId = reference.item))
                        }, Modifier.fillMaxWidth()) {
                            Text(reference.title, Modifier.weight(1f))
                            Text(Fmt.distance(reference.location.distanceTo(place.location)), color = secondaryText)
                        }
                    }
                    if (!storyLoading && story == null && nearby.isEmpty()) {
                        Text(kt("No matching article found here.", "Pro toto místo se nenašel odpovídající článek."), color = secondaryText)
                        TextButton({ discovery = null; loadStory() }) { Text(kt("Try again", "Zkusit znovu")) }
                    }
                }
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
                context.firstOrNull()?.let { summary ->
                    Surface(color = interfaceGround, shape = MaterialTheme.shapes.medium) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(kt("AI overview", "AI přehled místa"), color = interfaceAccentText, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            Text(summary, color = primaryText, style = MaterialTheme.typography.bodyMedium)
                            context.getOrNull(1)?.let { url -> TextButton({ uri.openUri(url) }) { Text("Wikipedia") } }
                        }
                    }
                }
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
