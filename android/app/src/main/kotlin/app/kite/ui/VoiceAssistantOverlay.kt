package app.kite.ui

import android.Manifest
import android.content.pm.PackageManager
import android.speech.SpeechRecognizer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun VoiceAssistantOverlay(
    model: AppModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = AssistantSettings.session
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val language = AppSettings.language.locale.toLanguageTag()

    var history by remember { mutableStateOf(listOf<MapAssistant.VoiceTurn>()) }
    var thinking by remember { mutableStateOf(false) }
    var lastUserText by remember { mutableStateOf("") }
    var lastAiText by remember { mutableStateOf("") }
    var statusError by remember { mutableStateOf<String?>(null) }
    var autoContinue by remember { mutableStateOf(true) }
    var silenceCount by remember { mutableIntStateOf(0) }

    lateinit var speech: InlineDictation

    fun buildContext(): Map<String, Any?> = buildMap {
        model.userLatLng?.let { put("userLocation", mapOf("lat" to it.lat, "lng" to it.lng)) }
        val nav = model.nav
        if (nav != null) {
            put("navigating", true)
            put("destination", nav.destination.name)
            nav.progress?.let { p ->
                put("remainingMinutes", kotlin.math.ceil(p.remainingSeconds / 60.0).toInt())
                put("remainingKm", kotlin.math.round(p.remainingMeters / 100.0) / 10.0)
            }
            put("speedKmh", kotlin.math.round(nav.speedMps * 3.6).toInt())
            nav.speedLimitKmh?.let { put("speedLimitKmh", kotlin.math.round(it).toInt()) }
        } else {
            put("navigating", false)
            model.selected?.let { put("selectedPlace", it.name) }
        }
    }

    fun startListening() {
        if (thinking) return
        Voice.stop()
        statusError = null
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            speech.start()
        }
    }

    fun handleUtterance(spokenInput: String) {
        val clean = spokenInput.trim()
        if (clean.isEmpty()) return
        silenceCount = 0
        lastUserText = clean
        statusError = null
        val activeSession = session
        if (activeSession == null) {
            statusError = kt("Set up an AI key in Settings first.", "Nejdřív nastav AI klíč v Nastavení.")
            return
        }
        val updatedHistory = history + MapAssistant.VoiceTurn("user", clean)
        history = updatedHistory
        thinking = true
        scope.launch {
            try {
                val reply = activeSession.run { profile ->
                    MapAssistant.converse(profile, updatedHistory, buildContext(), language)
                }
                lastAiText = reply.spoken
                history = updatedHistory + MapAssistant.VoiceTurn("assistant", reply.spoken)
                thinking = false

                // Execute any map/navigation action requested by the user.
                when (reply.action) {
                    "search_stop" -> if (reply.query.isNotBlank() && (model.nav != null || model.directions != null)) {
                        model.askAlongRoute(reply.query, null, activeSession, onHighwayOnly = reply.onHighwayOnly)
                    }
                    "navigate" -> if (reply.query.isNotBlank()) {
                        model.search(reply.query)
                    }
                    "search_place" -> if (reply.query.isNotBlank()) {
                        model.search(reply.query)
                    }
                }

                Voice.sayAndWait(reply.spoken, urgent = true)
                // Hands-free follow-up turn if no closing action took over the screen.
                if (autoContinue && reply.action == "none") {
                    delay(250)
                    startListening()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                thinking = false
                statusError = assistantError(e)
            }
        }
    }

    speech = remember(context) {
        InlineDictation(
            context = context,
            words = ::handleUtterance,
            error = { statusError = kt("Could not hear you. Tap mic to speak.", "Nebylo slyšet. Klepni na mikrofon.") },
            onErrorCode = { code ->
                if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    silenceCount++
                    if (silenceCount >= 2) {
                        statusError = kt("Tap the mic whenever you want to continue.", "Klepni na mikrofon, až budeš chtít pokračovat.")
                    }
                } else {
                    statusError = kt("Voice input unavailable right now.", "Hlasový vstup teď není dostupný.")
                }
            },
        )
    }

    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) speech.start()
        else statusError = kt("Microphone permission is needed to talk with AI.", "Pro hlasový rozhovor s AI je potřeba oprávnění mikrofonu.")
    }

    LaunchedEffect(Unit) {
        Voice.warmUp()
        if (session == null) {
            statusError = kt("Configure an AI API key in Settings → AI Assistant.", "Nastav AI API klíč v Nastavení → AI asistent.")
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            speech.start()
        } else {
            requestPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            speech.cancel()
            Voice.stop()
        }
    }

    BackHandler {
        speech.cancel()
        Voice.stop()
        onClose()
    }

    val pulseScale by animateFloatAsState(
        targetValue = when {
            speech.listening -> 1f + speech.rmsLevel * 0.28f
            Voice.speakingNow -> 1.12f
            else -> 1f
        },
        animationSpec = tween(120),
        label = "voice-pulse",
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        shape = RoundedCornerShape(26.dp),
        color = interfaceSheet.copy(alpha = 0.97f),
        tonalElevation = 8.dp,
        shadowElevation = 14.dp,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .size(40.dp)
                        .scale(pulseScale)
                        .clip(CircleShape)
                        .background(
                            when {
                                speech.listening -> interfaceAccent
                                Voice.speakingNow -> interfaceAccent.copy(alpha = 0.22f)
                                else -> interfaceSurface
                            }
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (Voice.speakingNow) Icons.Filled.GraphicEq else Icons.Filled.AutoAwesome,
                        null,
                        tint = if (speech.listening) interfaceOnAccent else interfaceAccentText,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            speech.listening -> kt("Listening…", "Poslouchám…")
                            thinking -> kt("Thinking…", "Přemýšlím…")
                            Voice.speakingNow -> kt("Speaking…", "Mluvím…")
                            else -> kt("Kite Voice AI", "Hlasový AI asistent")
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = primaryText,
                    )
                    Text(
                        kt("Hands-free co-pilot", "Hlasový parťák na cestu"),
                        style = MaterialTheme.typography.labelSmall,
                        color = secondaryText,
                    )
                }
                IconButton(onClick = {
                    speech.cancel()
                    Voice.stop()
                    onClose()
                }) {
                    Icon(Icons.Filled.Close, kt("Close", "Zavřít"), tint = secondaryText)
                }
            }

            if (speech.listening && speech.partialText.isNotBlank()) {
                Text(
                    "„${speech.partialText}“",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = interfaceAccentText,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (lastUserText.isNotBlank()) {
                Text(
                    "„$lastUserText“",
                    style = MaterialTheme.typography.bodySmall,
                    color = secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (thinking) {
                LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
            }

            if (lastAiText.isNotBlank()) {
                Surface(color = interfaceSurface, shape = RoundedCornerShape(16.dp)) {
                    Text(
                        lastAiText,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = primaryText,
                    )
                }
            }

            statusError?.let { err ->
                Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (Voice.speakingNow) {
                    FilledTonalButton(
                        onClick = {
                            Voice.stop()
                            startListening()
                        },
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Filled.Stop, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(kt("Interrupt & speak", "Přerušit a mluvit"), fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(
                        onClick = {
                            if (speech.listening) speech.cancel()
                            else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                startListening()
                            } else {
                                requestPermission.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        modifier = Modifier.weight(1f).height(46.dp),
                        enabled = !thinking && session != null,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(if (speech.listening) Icons.Filled.Stop else Icons.Filled.Mic, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (speech.listening) kt("Stop listening", "Zastavit") else kt("Speak", "Mluvit"),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}
