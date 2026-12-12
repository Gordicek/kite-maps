package app.kite.ui

import android.Manifest
import android.content.pm.PackageManager
import android.speech.SpeechRecognizer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DirectionsTransit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Streetview
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun VoiceAssistantOverlay(
    model: AppModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = AssistantSettings.session
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val defaultLang = remember {
        if (AppSettings.czechVoiceSearch || czechUi) "cs-CZ"
        else AppSettings.language.locale.toLanguageTag().ifBlank { "en-US" }
    }

    var activeLang by remember { mutableStateOf(defaultLang) }
    var history by remember { mutableStateOf(listOf<MapAssistant.VoiceTurn>()) }
    var thinking by remember { mutableStateOf(false) }
    var actionBadge by remember { mutableStateOf<String?>(null) }
    var lastUserText by remember { mutableStateOf("") }
    var lastAiText by remember { mutableStateOf("") }
    var transitRescueReport by remember { mutableStateOf<AppModel.VoiceTransitReport?>(null) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var autoContinue by remember { mutableStateOf(true) }
    var silenceCount by remember { mutableIntStateOf(0) }
    var preserveVoiceOnDispose by remember { mutableStateOf(false) }
    var lastSpeechDetectedLang by remember { mutableStateOf<String?>(null) }
    var utteranceGeneration by remember { mutableIntStateOf(0) }
    var typingMode by remember { mutableStateOf(false) }
    var typedInput by remember { mutableStateOf("") }
    var mutedReplies by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val currentOnClose by rememberUpdatedState(onClose)

    val isCzech = activeLang.startsWith("cs", ignoreCase = true)
    fun vt(en: String, cs: String) = if (activeLang.startsWith("cs", ignoreCase = true)) cs else en

    lateinit var speech: InlineDictation

    fun summarizeTransitTrip(trip: TransitTrip, now: Long): Map<String, Any?> {
        val rides = trip.rides
        val firstRide = rides.firstOrNull()
        val firstBoard = firstRide?.calls?.firstOrNull()
        val firstExit = firstRide?.calls?.lastOrNull()
        val live = firstRide?.tripId?.let { model.transitLive[it] }
        val departMs = live?.board?.departure ?: firstRide?.depart
        val arriveMs = live?.exit?.arrival ?: trip.arrive
        val delayMin = live?.board?.departureDelay?.let { kotlin.math.round(it / 60.0).toInt() }
            ?: firstRide?.delayMinutes
        return buildMap {
            put("totalMinutes", kotlin.math.ceil(trip.durationSeconds / 60.0).toInt())
            put("transfers", trip.transfers)
            departMs?.let { put("minutesUntilDeparture", kotlin.math.max(0, kotlin.math.ceil((it - now) / 60_000.0).toInt())) }
            arriveMs?.let { put("minutesToDestination", kotlin.math.max(0, kotlin.math.ceil((it - now) / 60_000.0).toInt())) }
            if (firstRide != null) {
                put("line", firstRide.line)
                put("mode", firstRide.mode)
                firstRide.headsign?.let { put("headsign", it) }
                put("boardStop", firstRide.fromName)
                (live?.board?.platform ?: firstBoard?.platform)?.let { put("boardPlatform", it) }
                put("exitStop", firstRide.toName)
                (live?.exit?.platform ?: firstExit?.platform)?.let { put("exitPlatform", it) }
                if (delayMin != null) put("delayMinutes", delayMin)
                if (live?.cancelled == true || firstRide.cancelled) put("cancelled", true)
                put("stopsCount", firstRide.stops)
            }
            if (rides.size > 1) {
                put("legs", rides.take(4).map { r ->
                    buildMap<String, Any?> {
                        put("line", r.line)
                        put("from", r.fromName)
                        r.calls.firstOrNull()?.platform?.let { put("platform", it) }
                        put("to", r.toName)
                        r.delayMinutes?.let { put("delayMinutes", it) }
                    }
                })
            }
        }
    }

    fun buildContext(): Map<String, Any?> = buildMap {
        val now = System.currentTimeMillis()
        put("activeLanguage", activeLang)
        model.userLatLng?.let { put("userLocation", mapOf("lat" to it.lat, "lng" to it.lng)) }
        AppSettings.home?.let { put("home", it.name) }
        AppSettings.work?.let { put("work", it.name) }
        AppSettings.parking?.let { put("parking", it.name) }
        if (AppSettings.placeShortcuts.isNotEmpty()) {
            put("shortcuts", AppSettings.placeShortcuts.take(15).map { it.name })
        }
        if (AppSettings.saved.isNotEmpty()) {
            put("savedPlaces", AppSettings.saved.take(25).map { it.name })
        }
        val nav = model.nav
        if (nav != null) {
            put("navigating", true)
            put("paused", nav.paused)
            put("destination", nav.destination.name)
            model.navigationPlace?.let { put("previewingPlaceDuringNav", it.name) }
            if (model.voiceSuggestedAlternative != null) put("hasFasterAlternativeReady", true)
            nav.stops.firstOrNull()?.let { put("nextStop", it.name) }
            if (nav.stops.isNotEmpty()) put("stops", nav.stops.map { it.name })
            val along = nav.progress?.alongMeters ?: 0.0
            nav.progress?.let { p ->
                put("remainingMinutes", kotlin.math.ceil(p.remainingSeconds / 60.0).toInt())
                put("remainingKm", kotlin.math.round(p.remainingMeters / 100.0) / 10.0)
            }
            put("speedKmh", kotlin.math.round(nav.speedMps * 3.6).toInt())
            nav.speedLimitKmh?.let { put("speedLimitKmh", kotlin.math.round(it).toInt()) }
            val upcomingWaze = nav.routeWaze
                .filter { it.along > along + 80.0 && AppSettings.shows(it.alert) }
                .sortedBy { it.along }
                .take(6)
                .map { placed ->
                    mapOf(
                        "kind" to placed.alert.kind.name.lowercase(),
                        "title" to placed.alert.title,
                        "street" to placed.alert.street.orEmpty(),
                        "kmAhead" to (kotlin.math.round((placed.along - along) / 100.0) / 10.0),
                    )
                }
            if (upcomingWaze.isNotEmpty()) put("wazeReportsAhead", upcomingWaze)
        } else {
            put("navigating", false)
            model.selected?.let { p ->
                put("selectedPlace", p.name)
                p.address?.let { put("selectedPlaceAddress", it) }
                p.category?.let { put("selectedPlaceCategory", it) }
                p.rating?.let { put("selectedPlaceRating", it) }
            }
            model.directions?.let { d ->
                put("plannedDestination", d.destination.name)
                put("plannedMode", d.mode.name.lowercase())
            }
        }
        model.transitGuidance?.let { tg ->
            val leg = tg.leg
            val live = leg?.tripId?.let { model.transitLive[it] }
            val boardCall = live?.board ?: leg?.calls?.firstOrNull()
            val exitCall = live?.exit ?: leg?.calls?.lastOrNull()
            val exitMs = exitCall?.arrival ?: leg?.arrive
            val nextCall = tg.nextStop ?: tg.scheduledNext(now, live)
            val stopsRem = if (leg != null && leg.calls.isNotEmpty() && nextCall != null) {
                val idx = leg.calls.indexOfFirst { it.name == nextCall.name }
                if (idx >= 0) (leg.calls.lastIndex - idx).coerceAtLeast(0) else null
            } else null
            val nextRide = tg.trip.legs.drop(tg.legIndex + 1).firstOrNull { !it.isWalk }
            put("transitRide", buildMap<String, Any?> {
                put("phase", tg.phase.name.lowercase())
                put("destination", tg.destination.name)
                if (leg != null) {
                    put("isWalk", leg.isWalk)
                    put("line", leg.line)
                    put("mode", leg.mode)
                    leg.headsign?.let { put("headsign", it) }
                    put("boardStop", leg.fromName)
                    boardCall?.platform?.let { put("boardPlatform", it) }
                    put("exitStop", leg.toName)
                    exitCall?.platform?.let { put("exitPlatform", it) }
                    val delayMin = (live?.board?.departureDelay ?: live?.exit?.arrivalDelay)
                        ?.let { kotlin.math.round(it / 60.0).toInt() }
                        ?: tg.liveDeparture?.delayMinutes
                        ?: leg.delayMinutes
                    if (delayMin != null) put("delayMinutes", delayMin)
                    if (live?.cancelled == true || leg.cancelled) put("cancelled", true)
                }
                nextCall?.name?.let { put("nextStop", it) }
                if (stopsRem != null) put("stopsUntilExit", stopsRem)
                exitMs?.let { put("minutesUntilExit", kotlin.math.max(0, kotlin.math.ceil((it - now) / 60_000.0).toInt())) }
                tg.trip.arrive?.let { put("minutesUntilDestination", kotlin.math.max(0, kotlin.math.ceil((it - now) / 60_000.0).toInt())) }
                if (nextRide != null) {
                    put("nextTransferLine", nextRide.line)
                    put("nextTransferStop", nextRide.fromName)
                    nextRide.calls.firstOrNull()?.platform?.let { put("nextTransferPlatform", it) }
                }
            })
        }
        val plannedTrip = model.directions?.pickedTrip ?: model.lastVoiceTransitTrip
        if (plannedTrip != null) {
            put("plannedTransit", summarizeTransitTrip(plannedTrip, now))
        }
        val activeStops = model.stopSearch
        if (activeStops != null) {
            put("stopSearchActive", true)
            put("stopSearchQuery", activeStops.query)
            if (activeStops.visibleResults.isNotEmpty()) {
                put("stopResults", activeStops.visibleResults.take(12).mapIndexed { i, c ->
                    buildMap<String, Any?> {
                        put("index", i + 1)
                        put("name", c.place.name)
                        c.place.category?.let { put("category", it) }
                        c.place.rating?.let { put("rating", it) }
                        (activeStops.fuelQuotes[c.place.id]?.labels?.firstOrNull() ?: c.place.fuelPrice)?.let { put("price", it) }
                        activeStops.detours[c.place.id]?.let { put("detourMinutes", kotlin.math.ceil(it / 60.0).toInt()) }
                    }
                })
            }
        } else if (model.visibleResults.isNotEmpty()) {
            put("visibleResults", model.visibleResults.take(12).mapIndexed { i, p ->
                buildMap<String, Any?> {
                    put("index", i + 1)
                    put("name", p.name)
                    p.category?.let { put("category", it) }
                    p.rating?.let { put("rating", it) }
                    (model.searchFuelQuotes[p.id]?.labels?.firstOrNull() ?: p.fuelPrice)?.let { put("price", it) }
                }
            })
        }
    }

    fun closeOverlay() {
        utteranceGeneration++
        preserveVoiceOnDispose = false
        thinking = false
        speech.cancel()
        Voice.stop()
        currentOnClose()
    }

    fun startListening(langOverride: String? = null) {
        if (thinking) return
        utteranceGeneration++
        preserveVoiceOnDispose = false
        Voice.stop()
        statusError = null
        lastSpeechDetectedLang = null
        val lang = langOverride ?: activeLang
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            speech.start(languageTag = lang, allowedLanguages = bilingualAllowedLanguages(lang))
        }
    }

    fun parseMode(raw: String): TravelMode? = when (raw) {
        "drive", "car", "driving" -> TravelMode.DRIVE
        "bike", "cycling", "bicycle" -> TravelMode.BIKE
        "walk", "walking", "foot" -> TravelMode.WALK
        else -> null
    }

    fun parseEngine(raw: String): RouteEngine? = when {
        "google" in raw -> RouteEngine.GOOGLE
        "mapbox" in raw -> RouteEngine.MAPBOX
        "valhalla" in raw -> RouteEngine.VALHALLA
        "osrm" in raw || "osm" in raw || "openstreet" in raw -> RouteEngine.OPENSTREETMAP
        else -> null
    }

    fun weatherSummaryText(code: Int, czech: Boolean): String = when (code) {
        0 -> if (czech) "jasno" else "clear sky"
        1, 2 -> if (czech) "polojasno" else "partly cloudy"
        3 -> if (czech) "zataženo" else "overcast"
        45, 48 -> if (czech) "mlha" else "fog"
        51, 53, 55, 56, 57 -> if (czech) "mrholení" else "drizzle"
        61, 63, 65, 66, 67, 80, 81, 82 -> if (czech) "déšť" else "rain"
        71, 73, 75, 77, 85, 86 -> if (czech) "sněžení" else "snow"
        95, 96, 99 -> if (czech) "bouřka" else "thunderstorm"
        else -> if (czech) "proměnlivo" else "variable conditions"
    }

    fun handleUtterance(spokenInput: String, fromTyping: Boolean = false) {
        val clean = spokenInput.trim()
        if (clean.isEmpty()) return
        silenceCount = 0
        lastUserText = clean
        statusError = null
        actionBadge = null
        transitRescueReport = null

        // Auto-detect Czech vs English immediately from SpeechRecognizer language detection + user's spoken text.
        val speechFallback = lastSpeechDetectedLang ?: activeLang
        lastSpeechDetectedLang = null
        val detectedLang = MapAssistant.detectVoiceLanguage(clean, speechFallback)
        if (detectedLang != activeLang) activeLang = detectedLang

        val activeSession = AssistantSettings.session
        if (activeSession == null) {
            statusError = vt("Set up an AI key in Settings first.", "Nejdřív nastav AI klíč v Nastavení.")
            return
        }
        val updatedHistory = history + MapAssistant.VoiceTurn("user", clean)
        history = updatedHistory
        preserveVoiceOnDispose = false
        thinking = true
        val myGen = ++utteranceGeneration
        val speakReply = !(mutedReplies || (fromTyping && AppSettings.voiceAiSilentTypedReplies))
        scope.launch {
            try {
                var usedProfile: AiProfile? = null
                val reply = activeSession.run { profile ->
                    usedProfile = profile
                    MapAssistant.converse(profile, updatedHistory, buildContext(), detectedLang)
                }
                if (myGen != utteranceGeneration) return@launch
                val replyLang = reply.language.ifBlank { detectedLang }
                val replyCzech = replyLang.startsWith("cs", ignoreCase = true)
                if (replyLang != activeLang) activeLang = replyLang
                var spokenToSay = reply.spoken

                var closeAfterSpeech = false
                var shouldKeepListening = !fromTyping && (reply.keepListening || reply.action in setOf(
                    "none", "show_place", "switch_language", "check_route", "check_weather",
                    "check_transit", "cheapest_fuel", "search_stop", "search_place",
                    "show_list", "focus_result", "show_map_overview", "plan_route", "plan_trip",
                ))
                var postSpeechAction: (() -> Unit)? = null

                when (reply.action) {
                    "show_place" -> if (reply.query.isNotBlank()) {
                        actionBadge = if (replyCzech) "Zobrazuji místo: ${reply.query}" else "Showing place: ${reply.query}"
                        val shown = model.voiceShowPlace(reply.query)
                        if (shown != null) {
                            actionBadge = if (replyCzech) "Na mapě: ${shown.name}" else "On map: ${shown.name}"
                            model.voiceAssistantCompact = true
                            if (model.nav != null) {
                                spokenToSay = if (replyCzech) {
                                    "Ukazuji ti ${shown.name} na mapě, navigace čeká na pozadí. Až budeš připravený, řekni pokračuj v navigaci, nebo přidej jako zastávku."
                                } else {
                                    "Showing ${shown.name} on the map while keeping your navigation active. Say resume navigation whenever you're ready, or add it as a stop."
                                }
                            }
                        } else {
                            actionBadge = null
                            spokenToSay = if (replyCzech) "Místo ${reply.query} se mi nepodařilo najít. Zkus to upřesnit."
                            else "I couldn't find ${reply.query} on the map. Could you be more specific?"
                        }
                        shouldKeepListening = !fromTyping
                    }
                    "resume_navigation" -> {
                        if (model.voiceResumeNavigation()) {
                            actionBadge = if (replyCzech) "Pokračuji v navigaci" else "Resuming navigation"
                            closeAfterSpeech = true
                            shouldKeepListening = false
                        } else {
                            spokenToSay = if (replyCzech) "Teď neběží žádná aktivní navigace." else "There is no active navigation right now."
                        }
                    }
                    "open_street_view" -> {
                        actionBadge = if (replyCzech) "Otevírám Street View…" else "Opening Street View…"
                        val opened = model.voiceOpenStreetView(reply.query.ifBlank { null })
                        if (opened != null) {
                            actionBadge = if (replyCzech) "Street View: $opened" else "Street View: $opened"
                            // Keep the orb around in compact form so voice stays usable inside Street View.
                            model.voiceAssistantCompact = true
                            closeAfterSpeech = false
                            shouldKeepListening = false
                        } else {
                            actionBadge = null
                            spokenToSay = if (replyCzech) "Nepodařilo se otevřít Street View pro toto místo." else "Couldn't open Street View for that location."
                        }
                    }
                    "check_route" -> {
                        actionBadge = if (replyCzech) "Kontroluji trasu a hlášení…" else "Checking route & alerts…"
                        val report = model.voiceCheckRouteAndAlternatives()
                        if (report != null) {
                            val alertDesc = if (report.alertsAhead.isEmpty()) {
                                if (replyCzech) "Na zbytku trasy nejsou hlášené žádné kolony ani nehody."
                                else "No traffic jams or incidents are reported ahead on your route."
                            } else {
                                val top = report.alertsAhead.take(3).joinToString(", ") { (a, dist) ->
                                    val km = kotlin.math.round(dist / 100.0) / 10.0
                                    if (replyCzech) "${localizeLabel(a.title)} za $km km" else "${a.title} in $km km"
                                }
                                if (replyCzech) "Na trase před tebou je: $top." else "Ahead on your route: $top."
                            }
                            val altDesc = if (report.fasterAlternative != null) {
                                val via = report.fasterAlternative.summary?.takeIf(String::isNotBlank)
                                if (replyCzech) {
                                    " Našel jsem rychlejší trasu${via?.let { " přes $it" }.orEmpty()}, která ušetří ${report.minutesSaved} minut. Mám na ni přepnout?"
                                } else {
                                    " I found a faster route${via?.let { " via $it" }.orEmpty()} saving ${report.minutesSaved} minutes. Should I switch to it?"
                                }
                            } else {
                                if (replyCzech) " Tvoje aktuální trasa je pořád nejrychlejší." else " Your current route is still the fastest."
                            }
                            spokenToSay = alertDesc + altDesc
                            actionBadge = if (report.fasterAlternative != null) {
                                if (replyCzech) "Rychlejší trasa (-${report.minutesSaved} min)" else "Faster route (-${report.minutesSaved} min)"
                            } else {
                                if (replyCzech) "Trasa zkontrolována" else "Route checked"
                            }
                        } else {
                            spokenToSay = if (replyCzech) "Pro kontrolu hlášení a alternativ spusť nejprve navigaci."
                            else "Start navigation first so I can check route alerts and alternatives."
                        }
                        shouldKeepListening = !fromTyping
                    }
                    "switch_alternative" -> {
                        val switched = model.voiceSwitchSuggestedAlternative()
                        if (switched != null) {
                            actionBadge = if (replyCzech) "Přepnuto na rychlejší trasu" else "Switched to faster route"
                            closeAfterSpeech = true
                            shouldKeepListening = false
                        } else {
                            spokenToSay = if (replyCzech) "Momentálně nemám připravenou žádnou rychlejší alternativu."
                            else "I don't have a faster alternative ready right now."
                        }
                    }
                    "check_weather" -> {
                        actionBadge = if (replyCzech) "Načítám počasí…" else "Checking weather…"
                        val report = model.voiceCheckWeather(reply.query.ifBlank { null }, reply.departureOffsetMinutes)
                        if (report != null && report.forecasts.isNotEmpty()) {
                            val first = report.forecasts.first()
                            val last = report.forecasts.last()
                            val maxRain = report.forecasts.mapNotNull { it.rainChance }.maxOrNull() ?: 0
                            val worstRisk = report.forecasts.mapNotNull { it.roadRisk }.firstOrNull()
                            val whenText = when {
                                report.offsetMinutes <= 10 -> if (replyCzech) "teď" else "right now"
                                report.offsetMinutes % 60 == 0 -> {
                                    val h = report.offsetMinutes / 60
                                    if (replyCzech) "za $h ${if (h == 1) "hodinu" else if (h in 2..4) "hodiny" else "hodin"}"
                                    else "in $h ${if (h == 1) "hour" else "hours"}"
                                }
                                else -> if (replyCzech) "za ${report.offsetMinutes} minut" else "in ${report.offsetMinutes} minutes"
                            }
                            val riskNote = when (worstRisk) {
                                RouteWeather.RoadRisk.ICE -> if (replyCzech) " Pozor na možné náledí." else " Watch out for possible ice."
                                RouteWeather.RoadRisk.SNOW -> if (replyCzech) " Na silnici může být sníh." else " Expect snow on the road."
                                RouteWeather.RoadRisk.WET -> if (replyCzech) " Silnice může být mokrá." else " Roads may be wet."
                                null -> ""
                            }
                            spokenToSay = if (report.isRoute) {
                                if (replyCzech) {
                                    "Počasí na trase do ${report.label} $whenText: ${first.celsius} až ${last.celsius} stupňů, ${weatherSummaryText(last.code, true)}, pravděpodobnost deště až $maxRain procent.$riskNote"
                                } else {
                                    "Route weather to ${report.label} $whenText: ${first.celsius} to ${last.celsius} degrees, ${weatherSummaryText(last.code, false)}, up to $maxRain percent rain chance.$riskNote"
                                }
                            } else {
                                if (replyCzech) {
                                    "Počasí pro ${report.label} $whenText: ${first.celsius} stupňů, ${weatherSummaryText(first.code, true)}, šance deště $maxRain procent.$riskNote"
                                } else {
                                    "Weather for ${report.label} $whenText: ${first.celsius} degrees, ${weatherSummaryText(first.code, false)}, $maxRain percent chance of rain.$riskNote"
                                }
                            }
                            actionBadge = "${first.celsius}°C · ${weatherSummaryText(first.code, replyCzech)}"
                        } else {
                            spokenToSay = if (replyCzech) "Předpověď počasí se teď nepodařilo načíst."
                            else "Couldn't load the weather forecast right now."
                        }
                        shouldKeepListening = !fromTyping
                    }
                    "check_transit" -> {
                        actionBadge = if (replyCzech) "Hledám spoje MHD…" else "Checking public transport…"
                        val tMode = reply.transitMode.ifBlank {
                            if (reply.query.isBlank()) "departures" else "route"
                        }
                        val report = model.voiceCheckTransit(tMode, reply.query.ifBlank { null })
                        if (report != null) {
                            when (report.mode) {
                                "departures" -> {
                                    if (report.departures.isEmpty()) {
                                        spokenToSay = if (replyCzech) "V okolí teď neodjíždí žádný spoj MHD."
                                        else "No upcoming public transport departures nearby right now."
                                    } else {
                                        val nowMs = System.currentTimeMillis()
                                        val listText = report.departures.take(3).joinToString("; ") { dep ->
                                            val mins = kotlin.math.max(0, kotlin.math.ceil((dep.time - nowMs) / 60_000.0).toInt())
                                            val delayTxt = dep.delayMinutes?.takeIf { it > 0 }?.let {
                                                if (replyCzech) " (zpoždění $it min)" else " ($it min delayed)"
                                            }.orEmpty()
                                            val platTxt = dep.platform?.takeIf(String::isNotBlank)?.let {
                                                if (replyCzech) ", nástupiště $it" else ", platform $it"
                                            }.orEmpty()
                                            if (replyCzech) "linka ${dep.line} směr ${dep.headsign} ze zastávky ${dep.stopName}$platTxt za $mins min$delayTxt"
                                            else "line ${dep.line} toward ${dep.headsign} from ${dep.stopName}$platTxt in $mins min$delayTxt"
                                        }
                                        spokenToSay = if (replyCzech) "Nejbližší odjezdy v okolí: $listText."
                                        else "Next nearby departures: $listText."
                                        actionBadge = if (replyCzech) "Odjezdy MHD v okolí" else "Nearby transit departures"
                                    }
                                }
                                "rescue", "nearest_stop_to", "route" -> {
                                    val trip = report.trip
                                    val firstRide = trip?.rides?.firstOrNull()
                                    if (trip != null && firstRide != null) {
                                        transitRescueReport = report
                                        val nowMs = System.currentTimeMillis()
                                        val depMs = report.departureMillis ?: firstRide.depart
                                        val mins = depMs?.let { kotlin.math.max(0, kotlin.math.ceil((it - nowMs) / 60_000.0).toInt()) }
                                        val clock = depMs?.let { Fmt.time(java.util.Date(it)) }
                                        val plat = report.boardingPlatform?.takeIf(String::isNotBlank)
                                            ?: firstRide.calls.firstOrNull()?.platform?.takeIf(String::isNotBlank)
                                        val headsign = report.headsign?.takeIf(String::isNotBlank)
                                            ?: firstRide.headsign?.takeIf(String::isNotBlank)
                                        val delay = report.delayMinutes?.takeIf { it > 0 } ?: firstRide.delayMinutes?.takeIf { it > 0 }
                                        val walkTxt = report.walkMetersToStop?.let { Fmt.distance(it) }
                                        val totalMin = kotlin.math.ceil(trip.durationSeconds / 60.0).toInt()

                                        val grounded = if (report.rescueOptions.isNotEmpty()) {
                                            usedProfile?.let { p ->
                                                runCatching {
                                                    withTimeoutOrNull(6_000L) {
                                                        MapAssistant.explainTransitRescue(
                                                            profile = p,
                                                            userRequest = clean,
                                                            targetName = report.targetName.orEmpty(),
                                                            options = report.rescueOptions,
                                                            language = replyLang,
                                                        )
                                                    }
                                                }.getOrNull()?.takeIf { it.isNotBlank() }
                                            }
                                        } else null

                                        spokenToSay = grounded ?: if (replyCzech) {
                                            "Dojdi na zastávku ${firstRide.fromName}" +
                                                (walkTxt?.let { " ($it pěšky)" }.orEmpty()) +
                                                (plat?.let { ", nástupiště $it" }.orEmpty()) +
                                                (headsign?.let { " — pozor, směr $it" }.orEmpty()) +
                                                ". Jede linka ${firstRide.line}" +
                                                (mins?.let { " za $it min" }.orEmpty()) +
                                                (clock?.let { " v $it" }.orEmpty()) +
                                                (delay?.let { " (zpoždění $it min)" }.orEmpty()) +
                                                ". Celkem $totalMin min. Klepni na tlačítko níže pro okamžitou navigaci."
                                        } else {
                                            "Walk to stop ${firstRide.fromName}" +
                                                (walkTxt?.let { " ($it walk)" }.orEmpty()) +
                                                (plat?.let { ", platform $it" }.orEmpty()) +
                                                (headsign?.let { " — make sure it's toward $it" }.orEmpty()) +
                                                ". Take line ${firstRide.line}" +
                                                (mins?.let { " in $it min" }.orEmpty()) +
                                                (clock?.let { " at $it" }.orEmpty()) +
                                                (delay?.let { " ($it min delayed)" }.orEmpty()) +
                                                ". Total $totalMin min. Tap below to start navigation."
                                        }
                                        actionBadge = buildString {
                                            append(firstRide.line)
                                            if (headsign != null) append(" → ").append(headsign)
                                            append(" · ").append(firstRide.fromName)
                                            if (plat != null) append(" ($plat)")
                                        }
                                        // Keep card open so the 1-tap walk+MHD button is right there!
                                        model.voiceAssistantCompact = false
                                    } else {
                                        spokenToSay = if (replyCzech) "Nepodařilo se najít spojení MHD pro ${report.targetName ?: "tento cíl"}."
                                        else "Couldn't find a public transport connection to ${report.targetName ?: "that destination"}."
                                    }
                                }
                            }
                        } else {
                            spokenToSay = if (replyCzech) "Data o veřejné dopravě se teď nepodařilo načíst."
                            else "Couldn't load public transport data right now."
                        }
                        shouldKeepListening = !fromTyping
                    }
                    "cheapest_fuel" -> {
                        actionBadge = if (replyCzech) "Hledám nejlevnější palivo…" else "Finding cheapest fuel…"
                        val best = model.voiceFindCheapestFuel()
                        if (best != null) {
                            val (station, price) = best
                            actionBadge = "${station.name}${price?.let { " · $it" }.orEmpty()}"
                            model.voiceAssistantCompact = true
                            spokenToSay = if (replyCzech) {
                                "Nejlepší volba v okolí je ${station.name}${price?.let { " za $it" }.orEmpty()}. Ukázal jsem ji na mapě — chceš ji přidat jako zastávku nebo tam navigovat?"
                            } else {
                                "The best fuel option nearby is ${station.name}${price?.let { " at $it" }.orEmpty()}. I showed it on the map — want to add it as a stop or navigate there?"
                            }
                        } else {
                            spokenToSay = if (replyCzech) "V okolí se nepodařilo najít čerpací stanici s cenou."
                            else "Couldn't find a nearby gas station with prices."
                        }
                        shouldKeepListening = !fromTyping
                    }
                    "save_parking" -> {
                        if (model.voiceSaveParking()) {
                            actionBadge = if (replyCzech) "Parkování uloženo" else "Parking saved"
                        } else {
                            spokenToSay = if (replyCzech) "Čekám na GPS polohu, parkování se zatím nedalo uložit."
                            else "Waiting for GPS fix, couldn't save parking yet."
                        }
                        shouldKeepListening = false
                    }
                    "save_place" -> {
                        val saved = model.voiceSavePlace(reply.query.ifBlank { null })
                        if (saved != null) {
                            actionBadge = if (replyCzech) "Uloženo: ${saved.name}" else "Saved: ${saved.name}"
                        } else {
                            spokenToSay = if (replyCzech) "Nenašel jsem místo k uložení." else "I couldn't find a place to save."
                        }
                        shouldKeepListening = !fromTyping
                    }
                    "nav_control" -> {
                        if (model.voiceApplyControl(reply.controlCommand)) {
                            actionBadge = if (replyCzech) "Nastavení změněno" else "Setting updated"
                        }
                        shouldKeepListening = !fromTyping
                    }
                    "start_navigation", "navigate" -> {
                        val mode = parseMode(reply.travelMode)
                        val engine = parseEngine(reply.routeEngine)
                        val avoidTolls = when (reply.routePreference) {
                            "no_tolls" -> true
                            "fastest" -> false
                            else -> null
                        }
                        val avoidHighways = when (reply.routePreference) {
                            "no_highways" -> true
                            "fastest" -> false
                            else -> null
                        }
                        actionBadge = if (replyCzech) "Spouštím navigaci…" else "Starting navigation…"
                        val activeTrip = model.lastOutingPlan.takeIf { reply.query.isBlank() }
                        if (activeTrip != null) {
                            actionBadge = if (replyCzech) "Naviguji výlet: ${activeTrip.draft.title}" else "Navigating trip: ${activeTrip.draft.title}"
                            preserveVoiceOnDispose = true
                            closeAfterSpeech = true
                            shouldKeepListening = false
                            postSpeechAction = {
                                model.outingSheetOpen = false
                                model.openSavedPlan(activeTrip.savedPlan(), fromOuting = true)
                                model.startNavigation()
                            }
                        } else {
                            // Resolve target BEFORE speaking so confirmation TTS finishes cleanly before Navigator speaks!
                            val target = model.voiceResolveNavigationTarget(reply.query.ifBlank { null })
                            if (target != null) {
                                actionBadge = if (replyCzech) "Naviguji: ${target.name}" else "Navigating: ${target.name}"
                                preserveVoiceOnDispose = true
                                closeAfterSpeech = true
                                shouldKeepListening = false
                                postSpeechAction = {
                                    model.voiceLaunchNavigation(
                                        place = target,
                                        travelMode = mode,
                                        engine = engine,
                                        avoidTolls = avoidTolls,
                                        avoidHighways = avoidHighways,
                                    )
                                }
                            } else {
                                actionBadge = null
                                spokenToSay = if (replyCzech) "Cíl se nepodařilo najít. Řekni prosím přesnější název místa."
                                else "I couldn't find that destination. Please tell me the place name again."
                                shouldKeepListening = !fromTyping
                            }
                        }
                    }
                    "plan_route" -> {
                        val mode = parseMode(reply.travelMode)
                        val engine = parseEngine(reply.routeEngine)
                        actionBadge = if (replyCzech) "Plánuji trasu…" else "Planning route…"
                        val target = model.voicePlanRoute(reply.query.ifBlank { null }, travelMode = mode, engine = engine)
                        if (target != null) {
                            actionBadge = if (replyCzech) "Trasa: ${target.name}" else "Route: ${target.name}"
                            model.voiceAssistantCompact = true
                            shouldKeepListening = !fromTyping
                        } else {
                            actionBadge = null
                            spokenToSay = if (replyCzech) "Cíl trasy se nepodařilo najít."
                            else "I couldn't find that destination for the route."
                            shouldKeepListening = !fromTyping
                        }
                    }
                    "plan_trip" -> {
                        val tripPrompt = reply.query.ifBlank { clean }
                        actionBadge = if (replyCzech) "Plánuji výlet na mapě…" else "Planning trip on map…"
                        model.openOutingPlanner(tripPrompt, autoSubmit = true)
                        model.voiceAssistantCompact = true
                        closeAfterSpeech = false
                        shouldKeepListening = !fromTyping
                    }
                    "search_stop" -> if (reply.query.isNotBlank() && (model.nav != null || model.directions != null)) {
                        actionBadge = if (replyCzech) "Hledám po trase: ${reply.query}" else "Searching along route: ${reply.query}"
                        model.askAlongRoute(reply.query, null, activeSession, onHighwayOnly = reply.onHighwayOnly)
                        if (reply.sameSideOnly) model.filterSameSideStops(true)
                        model.voiceAssistantCompact = true
                        closeAfterSpeech = false
                        shouldKeepListening = !fromTyping
                    }
                    "add_stop" -> if (reply.query.isNotBlank() && model.nav != null) {
                        actionBadge = if (replyCzech) "Přidávám zastávku…" else "Adding stop…"
                        val added = model.voiceResolveAddableStop(reply.query)
                        if (added != null) {
                            actionBadge = if (replyCzech) "Přidána zastávka: ${added.name}" else "Added stop: ${added.name}"
                            preserveVoiceOnDispose = true
                            closeAfterSpeech = true
                            shouldKeepListening = false
                            postSpeechAction = { model.voiceCommitAddStop(added) }
                        } else {
                            actionBadge = null
                            spokenToSay = if (replyCzech) "Zastávku ${reply.query} se nepodařilo přidat."
                            else "I couldn't add ${reply.query} as a stop."
                            shouldKeepListening = !fromTyping
                        }
                    }
                    "search_place" -> if (reply.query.isNotBlank()) {
                        if (model.nav != null) {
                            // Never leave active navigation when searching for supermarkets/places!
                            actionBadge = if (replyCzech) "Hledám po trase: ${reply.query}" else "Searching along route: ${reply.query}"
                            model.askAlongRoute(reply.query, null, activeSession, onHighwayOnly = reply.onHighwayOnly)
                            if (reply.sameSideOnly) model.filterSameSideStops(true)
                        } else {
                            actionBadge = if (replyCzech) "Hledám: ${reply.query}" else "Searching: ${reply.query}"
                            model.search(reply.query)
                        }
                        model.voiceAssistantCompact = true
                        closeAfterSpeech = false
                        shouldKeepListening = !fromTyping
                    }
                    "show_list" -> {
                        if (model.voiceShowFullList()) {
                            actionBadge = if (replyCzech) "Otevírám seznam" else "Opening list"
                            model.voiceAssistantCompact = true
                        } else {
                            spokenToSay = if (replyCzech) "Teď není otevřený žádný seznam výsledků."
                            else "There is no results list open right now."
                        }
                        shouldKeepListening = !fromTyping
                    }
                    "focus_result" -> {
                        val focused = model.voiceFocusResult(reply.query, reply.resultIndex)
                        if (focused != null) {
                            actionBadge = if (replyCzech) "Na mapě: ${focused.name}" else "On map: ${focused.name}"
                            model.voiceAssistantCompact = true
                            spokenToSay = if (replyCzech) {
                                "Ukazuji ${focused.name} na mapě. Chceš tam navigovat nebo ho přidat jako zastávku?"
                            } else {
                                "Showing ${focused.name} on the map. Want to navigate there or add it as a stop?"
                            }
                        } else {
                            spokenToSay = if (replyCzech) "Toto místo jsem v aktuálním seznamu nenašel."
                            else "I couldn't find that place in the current list."
                        }
                        shouldKeepListening = !fromTyping
                    }
                    "show_map_overview" -> {
                        if (model.voiceShowMapOverview()) {
                            actionBadge = if (replyCzech) "Přehled na mapě" else "Map overview"
                            model.voiceAssistantCompact = true
                        }
                        shouldKeepListening = !fromTyping
                    }
                    "stop_navigation" -> if (model.nav != null) {
                        actionBadge = if (replyCzech) "Ukončuji navigaci" else "Stopping navigation"
                        model.endNavigation()
                        closeAfterSpeech = true
                        shouldKeepListening = false
                    }
                    "switch_language" -> {
                        actionBadge = if (replyCzech) "Jazyk přepnut do češtiny" else "Switched to English"
                        shouldKeepListening = !fromTyping
                    }
                }

                if (myGen != utteranceGeneration) return@launch
                thinking = false
                lastAiText = spokenToSay
                history = updatedHistory + MapAssistant.VoiceTurn("assistant", spokenToSay)
                if (speakReply) {
                    Voice.sayAndWait(spokenToSay, urgent = true, languageTag = replyLang, aiProfile = usedProfile)
                }
                if (myGen != utteranceGeneration) return@launch
                postSpeechAction?.invoke()
                if (closeAfterSpeech) {
                    delay(if (speakReply) 180L else 450L)
                    currentOnClose()
                } else if (autoContinue && shouldKeepListening && !typingMode) {
                    delay(220)
                    startListening(replyLang)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (myGen == utteranceGeneration) {
                    thinking = false
                    statusError = assistantError(e)
                }
            }
        }
    }

    speech = remember(context) {
        InlineDictation(
            context = context,
            words = { handleUtterance(it, fromTyping = false) },
            error = { statusError = vt("Could not hear you. Tap mic to speak.", "Nebylo slyšet. Klepni na mikrofon.") },
            onErrorCode = { code ->
                if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    silenceCount++
                    if (silenceCount >= 2) {
                        statusError = vt("Tap the mic whenever you want to continue.", "Klepni na mikrofon, až budeš chtít pokračovat.")
                    }
                } else {
                    statusError = vt("Voice input unavailable right now.", "Hlasový vstup teď není dostupný.")
                }
            },
            onLanguageDetected = { detected -> lastSpeechDetectedLang = detected },
        )
    }

    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) speech.start(languageTag = activeLang, allowedLanguages = bilingualAllowedLanguages(activeLang))
        else statusError = vt("Microphone permission is needed to talk with AI.", "Pro hlasový rozhovor s AI je potřeba oprávnění mikrofonu.")
    }

    LaunchedEffect(Unit) {
        Voice.warmUp()
        if (session == null) {
            statusError = vt("Configure an AI API key in Settings → AI Assistant.", "Nastav AI API klíč v Nastavení → AI asistent.")
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            speech.start(languageTag = activeLang, allowedLanguages = bilingualAllowedLanguages(activeLang))
        } else {
            requestPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            speech.cancel()
            if (!preserveVoiceOnDispose) Voice.stop()
        }
    }

    BackHandler { closeOverlay() }

    val pulseScale by animateFloatAsState(
        targetValue = when {
            speech.listening -> 1f + speech.rmsLevel * 0.30f
            Voice.speakingNow -> 1.12f
            else -> 1f
        },
        animationSpec = tween(110),
        label = "voice-pulse",
    )

    if (model.voiceAssistantCompact) {
        // Floating Voice AI Orb ("mluvící kolečko") — never covers place cards, stop lists, or navigation controls!
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val whisper = when {
                speech.listening && speech.partialText.isNotBlank() -> "„${speech.partialText}“"
                thinking -> vt("Thinking…", "Přemýšlím…")
                Voice.speakingNow -> actionBadge ?: vt("Speaking…", "Mluvím…")
                speech.listening -> vt("Listening…", "Poslouchám…")
                actionBadge != null -> actionBadge
                else -> null
            }
            AnimatedVisibility(visible = whisper != null, enter = fadeIn(), exit = fadeOut()) {
                whisper?.let { text ->
                    Surface(
                        onClick = { model.voiceAssistantCompact = false },
                        shape = RoundedCornerShape(18.dp),
                        color = interfaceSheet,
                        border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.32f)),
                        shadowElevation = 10.dp,
                        modifier = Modifier.widthIn(max = 215.dp),
                    ) {
                        Text(
                            text,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                Surface(
                    onClick = {
                        when {
                            Voice.speakingNow -> {
                                Voice.stop()
                                startListening()
                            }
                            speech.listening -> model.voiceAssistantCompact = false
                            !thinking && session != null -> {
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                    startListening()
                                } else {
                                    model.voiceAssistantCompact = false
                                    requestPermission.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                            else -> model.voiceAssistantCompact = false
                        }
                    },
                    modifier = Modifier.size(56.dp).scale(pulseScale),
                    shape = CircleShape,
                    color = if (speech.listening) interfaceAccent else interfaceSheet,
                    border = BorderStroke(2.dp, interfaceAccent),
                    shadowElevation = 14.dp,
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (thinking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.6.dp,
                                color = interfaceAccentText,
                            )
                        } else {
                            Icon(
                                when {
                                    Voice.speakingNow -> Icons.Filled.GraphicEq
                                    speech.listening -> Icons.Filled.Mic
                                    else -> Icons.Filled.AutoAwesome
                                },
                                contentDescription = vt("Kite Voice AI", "Hlasová AI Kite"),
                                tint = if (speech.listening) interfaceOnAccent else interfaceAccentText,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
                // Tiny top-end close badge so user can dismiss the floating orb with 1 tap.
                Surface(
                    onClick = ::closeOverlay,
                    modifier = Modifier.align(Alignment.TopEnd).size(22.dp),
                    shape = CircleShape,
                    color = interfaceSheet,
                    border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.35f)),
                    shadowElevation = 4.dp,
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, vt("Close", "Zavřít"), tint = secondaryText, modifier = Modifier.size(13.dp))
                    }
                }
            }
        }
        return
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .animateContentSize(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)),
        shape = RoundedCornerShape(28.dp),
        color = interfaceSheet,
        border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.28f)),
        tonalElevation = 10.dp,
        shadowElevation = 18.dp,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .size(42.dp)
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
                            speech.listening -> vt("Listening…", "Poslouchám…")
                            thinking -> vt("Thinking…", "Přemýšlím…")
                            Voice.speakingNow -> vt("Speaking…", "Mluvím…")
                            else -> vt("Kite Voice AI", "Hlasová AI Kite")
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = primaryText,
                    )
                    Text(
                        vt("Nav · Weather · Transit · Street View", "Navigace · Počasí · MHD · Street View"),
                        style = MaterialTheme.typography.labelSmall,
                        color = secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // Quick language switch pill (auto-switches when user speaks Czech/English too)
                Surface(
                    onClick = {
                        activeLang = if (isCzech) "en-US" else "cs-CZ"
                        if (speech.listening) startListening(activeLang)
                    },
                    shape = CircleShape,
                    color = interfaceSurface,
                    border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.28f)),
                ) {
                    Row(
                        Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Translate, null, Modifier.size(13.dp), tint = interfaceAccentText)
                        Text(
                            if (isCzech) "CZ" else "EN",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = interfaceAccentText,
                        )
                    }
                }
                IconButton(
                    onClick = {
                        typingMode = false
                        keyboard?.hide()
                        model.voiceAssistantCompact = true
                    },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(Icons.Filled.KeyboardArrowDown, vt("Minimize to orb", "Sbalit na kolečko"), tint = secondaryText, modifier = Modifier.size(22.dp))
                }
                IconButton(
                    onClick = ::closeOverlay,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(Icons.Filled.Close, vt("Close", "Zavřít"), tint = secondaryText, modifier = Modifier.size(20.dp))
                }
            }

            AnimatedVisibility(visible = actionBadge != null, enter = fadeIn(), exit = fadeOut()) {
                actionBadge?.let { badge ->
                    Surface(
                        color = interfaceAccent.copy(alpha = 0.13f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                when {
                                    "navig" in badge.lowercase() -> Icons.Filled.Navigation
                                    "trip" in badge.lowercase() || "výlet" in badge.lowercase() -> Icons.Filled.Route
                                    else -> Icons.Filled.Place
                                },
                                null,
                                Modifier.size(16.dp),
                                tint = interfaceAccentText,
                            )
                            Text(
                                badge,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = interfaceAccentText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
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

            transitRescueReport?.let { rescue ->
                val trip = rescue.trip
                val target = rescue.target
                val firstRide = trip?.rides?.firstOrNull()
                if (trip != null && target != null && firstRide != null) {
                    val nowMs = System.currentTimeMillis()
                    val depMs = rescue.departureMillis ?: firstRide.depart
                    val minsUntil = depMs?.let { kotlin.math.max(0, kotlin.math.ceil((it - nowMs) / 60_000.0).toInt()) }
                    val clock = depMs?.let { Fmt.time(java.util.Date(it)) }
                    val plat = rescue.boardingPlatform?.takeIf(String::isNotBlank)
                        ?: firstRide.calls.firstOrNull()?.platform?.takeIf(String::isNotBlank)
                    val headsign = rescue.headsign?.takeIf(String::isNotBlank)
                        ?: firstRide.headsign?.takeIf(String::isNotBlank)
                    val delayMin = rescue.delayMinutes?.takeIf { it > 0 } ?: firstRide.delayMinutes?.takeIf { it > 0 }
                    val walkMeters = rescue.walkMetersToStop
                    val walkMin = rescue.walkSecondsToStop?.let { kotlin.math.max(1, kotlin.math.ceil(it / 60.0).toInt()) }
                    val totalMin = kotlin.math.max(1, kotlin.math.ceil(trip.durationSeconds / 60.0).toInt())

                    Surface(
                        color = interfaceAccent.copy(alpha = 0.09f),
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.30f)),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LineChip(firstRide)
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        headsign?.let { vt("Toward $it", "Směr $it") }
                                            ?: (rescue.targetName ?: target.name),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val timeLine = buildString {
                                        if (minsUntil != null) {
                                            append(if (minsUntil <= 0) vt("Departing now", "Odjíždí teď") else vt("In $minsUntil min", "Za $minsUntil min"))
                                        }
                                        if (!clock.isNullOrBlank()) {
                                            if (isNotEmpty()) append(" · ")
                                            append(clock)
                                        }
                                        if (delayMin != null) {
                                            append(vt(" (+$delayMin min late)", " (+$delayMin min zpoždění)"))
                                        }
                                    }
                                    if (timeLine.isNotEmpty()) {
                                        Text(
                                            timeLine,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (delayMin != null) Vela.camera else interfaceAccentText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Surface(
                                    color = interfaceSurface,
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text(
                                        vt("$totalMin min", "$totalMin min"),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = primaryText,
                                    )
                                }
                            }

                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.DirectionsWalk,
                                    null,
                                    Modifier.size(16.dp),
                                    tint = interfaceAccentText,
                                )
                                Text(
                                    buildString {
                                        append(rescue.boardingStopName ?: firstRide.fromName)
                                        if (plat != null) append(vt(" · Plat. $plat", " · Nást. $plat"))
                                        if (walkMeters != null) {
                                            append(" · ")
                                            append(Fmt.distance(walkMeters))
                                            if (walkMin != null) append(" ($walkMin min)")
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = primaryText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            if (rescue.oppositeDirectionNearby) {
                                Surface(
                                    color = Vela.camera.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.Filled.Warning, null, Modifier.size(14.dp), tint = Vela.camera)
                                        Text(
                                            if (headsign != null) {
                                                vt("Check street side — board toward $headsign", "Pozor na stranu ulice — nástup směr $headsign")
                                            } else {
                                                vt("Check street side — opposite platform nearby", "Pozor na stranu ulice — protisměrná zastávka je blízko")
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = primaryText,
                                        )
                                    }
                                }
                            }

                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = {
                                        transitRescueReport = null
                                        model.startTransitRescueNavigation(trip, target)
                                        closeOverlay()
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = interfaceAccent,
                                        contentColor = Color.White,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                ) {
                                    Icon(Icons.Filled.Navigation, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        vt("Walk to stop & ride MHD", "Navigovat na zastávku a jet MHD"),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (rescue.alternatives.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = {
                                            val allTrips = listOf(trip) + rescue.alternatives
                                            model.directions = DirectionsState(
                                                destination = target,
                                                mode = TravelMode.WALK,
                                                transit = true,
                                                trips = allTrips,
                                                trip = 0,
                                                transitSource = trip.provider.wire,
                                            )
                                            model.tab = AppTab.MAP
                                            closeOverlay()
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                    ) {
                                        Text(
                                            vt("More", "Další"),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            statusError?.let { err ->
                Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            val allowTyping = AppSettings.voiceAiTextInput
            if (allowTyping && typingMode) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = typedInput,
                        onValueChange = { typedInput = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        enabled = !thinking && session != null,
                        placeholder = {
                            Text(
                                vt("Type to Kite AI…", "Napiš zprávu Kite AI…"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        shape = RoundedCornerShape(16.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            val text = typedInput.trim()
                            if (text.isNotEmpty() && !thinking) {
                                typedInput = ""
                                keyboard?.hide()
                                handleUtterance(text, fromTyping = true)
                            }
                        }),
                    )
                    FilledIconButton(
                        onClick = {
                            val text = typedInput.trim()
                            if (text.isNotEmpty() && !thinking) {
                                typedInput = ""
                                keyboard?.hide()
                                handleUtterance(text, fromTyping = true)
                            }
                        },
                        enabled = typedInput.isNotBlank() && !thinking && session != null,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, vt("Send", "Odeslat"), Modifier.size(20.dp))
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (Voice.speakingNow) {
                    FilledTonalButton(
                        onClick = {
                            Voice.stop()
                            typingMode = false
                            startListening()
                        },
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Filled.Stop, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(vt("Interrupt & speak", "Přerušit a mluvit"), fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(
                        onClick = {
                            typingMode = false
                            keyboard?.hide()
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
                            if (speech.listening) vt("Stop listening", "Zastavit") else vt("Speak", "Mluvit"),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                if (allowTyping) {
                    FilledTonalIconButton(
                        onClick = {
                            val next = !typingMode
                            typingMode = next
                            if (next) {
                                speech.cancel()
                                Voice.stop()
                            } else {
                                keyboard?.hide()
                            }
                        },
                        modifier = Modifier.size(46.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (typingMode) interfaceAccent else interfaceSurface,
                            contentColor = if (typingMode) interfaceOnAccent else interfaceAccentText,
                        ),
                    ) {
                        Icon(Icons.Filled.Keyboard, vt("Type message", "Psát zprávu"), Modifier.size(20.dp))
                    }
                }
                FilledTonalIconButton(
                    onClick = {
                        mutedReplies = !mutedReplies
                        if (mutedReplies) Voice.stop()
                    },
                    modifier = Modifier.size(46.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = if (mutedReplies) interfaceChip else interfaceSurface,
                        contentColor = if (mutedReplies) secondaryText else interfaceAccentText,
                    ),
                ) {
                    Icon(
                        if (mutedReplies) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        vt("Toggle spoken replies", "Přepnout hlasové odpovědi"),
                        Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}
