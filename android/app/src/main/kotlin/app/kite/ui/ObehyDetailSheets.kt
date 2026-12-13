package app.kite.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsTransit
import androidx.compose.material.icons.filled.Place
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

internal sealed interface ObehyScreen {
    data object Search : ObehyScreen
    data class Line(val id: String, val label: String) : ObehyScreen
    data class Trip(val id: String, val date: String, val label: String) : ObehyScreen
    data class TripKey(val namespace: String, val id: String, val date: String) : ObehyScreen
    data class Vehicle(val id: String, val current: ObehyVehicle? = null) : ObehyScreen
    data class Alert(val id: String) : ObehyScreen
    data object Circulations : ObehyScreen
}

private enum class Catalogue { STOPS, LINES, VEHICLES, ALERTS, CIRCULATIONS }
private enum class TripPanel { STOPS, COMPOSITION, CIRCULATION, HISTORY, ALERTS }
private enum class LinePanel { OVERVIEW, TIMETABLE, TRIPS }

@Composable
internal fun ObehyDetailSheets(model: AppModel, root: ObehyScreen, close: () -> Unit) {
    var stack by remember(root) { mutableStateOf(listOf(root)) }
    val screen = stack.last()
    val open: (ObehyScreen) -> Unit = { target ->
        val existing = stack.indexOf(target)
        stack = if (existing < 0) stack + target else stack.take(existing + 1)
    }
    val back: () -> Unit = { if (stack.size > 1) stack = stack.dropLast(1) else close() }
    val title = when (screen) {
        ObehyScreen.Search -> kt("Czech public transport", "Česká veřejná doprava")
        ObehyScreen.Circulations -> kt("Vehicle circulations", "Oběhy vozidel")
        is ObehyScreen.Line -> screen.label
        is ObehyScreen.Trip -> screen.label
        is ObehyScreen.TripKey -> kt("Service details", "Detail spoje")
        is ObehyScreen.Vehicle -> kt("Vehicle details", "Detail vozidla")
        is ObehyScreen.Alert -> kt("Service alert", "Výluka a omezení")
    }
    fun map(paths: List<List<LatLng>>, stops: List<Place>, colorHex: String? = null) {
        if (paths.isEmpty() && stops.size < 2) return
        val vehicle = model.focusedVehicle?.takeIf { screen is ObehyScreen.Trip && it.tripId == screen.id }
        close()
        model.showObehyRouteOnMap(paths, stops, colorHex, frameRoute = true, vehicle = vehicle)
    }
    // One window for the whole drill-down. Never dismiss a child window while its
    // predictive-back animation or composition polling is still running.
    FullScreenDialog(back) {
        var height by remember { mutableStateOf(SheetDetent.FULL) }
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .26f)).tap(back))
            BottomSheet(height, { height = it }, maxHeight, fullFraction = 1f, edgeToEdge = true,
                allowPeek = false, opaque = true, onDismiss = back, header = {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, kt("Back", "Zpět"), tint = primaryText) }
                        Text(title, Modifier.weight(1f), color = primaryText, fontSize = KType.headline,
                            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(close) { Icon(Icons.Filled.Close, kt("Close", "Zavřít"), tint = secondaryText) }
                    }
                }) {
                key(screen) {
                    when (screen) {
                        ObehyScreen.Search -> ObehyCatalogue(open) { stop ->
                            close()
                            model.tab = AppTab.MAP
                            model.showTransitStop(stop)
                            model.frame(listOf(stop.location), bottomFraction = 0.42f, top = 110, singlePointZoom = 15.0)
                        }
                        ObehyScreen.Circulations -> ObehyCirculations(open)
                        is ObehyScreen.Line -> ObehyLine(model, screen, open, ::map)
                        is ObehyScreen.Trip -> ObehyTrip(model, screen, open, ::map)
                        is ObehyScreen.TripKey -> ObehyResolvedTrip(screen, open)
                        is ObehyScreen.Vehicle -> ObehyVehicleDetails(model, screen, open, close)
                        is ObehyScreen.Alert -> ObehyAlertDetails(screen)
                    }
                }
            }
        }
    }
}

@Composable
private fun ObehyCatalogue(open: (ObehyScreen) -> Unit, selectStop: (Place) -> Unit) {
    var mode by remember { mutableStateOf(Catalogue.STOPS) }
    var query by remember { mutableStateOf("") }
    val source = rememberObehy(mode, query) {
        if (query.trim().length < 2 && mode != Catalogue.ALERTS) return@rememberObehy emptyMap()
        delay(300)
        when (mode) {
            Catalogue.STOPS -> ObehyApi.Passenger.stops(q = query.trim(), limit = 30)
            Catalogue.LINES -> ObehyApi.Passenger.lines(query.trim())
            Catalogue.VEHICLES -> ObehyApi.Passenger.vehicles(q = query.trim(), limit = 30)
            Catalogue.ALERTS -> ObehyApi.Passenger.alerts()
            Catalogue.CIRCULATIONS -> emptyMap()
        }
    }
    ObehyList {
        item {
            FilterRail(Catalogue.entries, mode, {
                when (it) {
                    Catalogue.STOPS -> kt("Stops", "Zastávky")
                    Catalogue.LINES -> kt("Lines", "Linky")
                    Catalogue.VEHICLES -> kt("Vehicles", "Vozidla")
                    Catalogue.ALERTS -> kt("Alerts", "Výluky")
                    Catalogue.CIRCULATIONS -> kt("Circulations", "Oběhy")
                }
            }) { if (it == Catalogue.CIRCULATIONS) open(ObehyScreen.Circulations) else mode = it }
        }
        if (mode != Catalogue.ALERTS) item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(kt("Search", "Vyhledat")) })
        }
        val record = source.data
        val rows = record?.rows(when (mode) {
            Catalogue.STOPS -> "stops"
            Catalogue.LINES -> "lines"
            Catalogue.VEHICLES -> "vehicles"
            Catalogue.ALERTS -> "alerts"
            Catalogue.CIRCULATIONS -> "rows"
        }).orEmpty()
        if (query.trim().length >= 2 || mode == Catalogue.ALERTS) contentState(source, rows.isEmpty())
        items(rows) { row ->
            when (mode) {
                Catalogue.STOPS -> ObehyApi.stopPlace(row)?.let { place ->
                    ObehyRow(place.name, row.string("municipality")) { selectStop(place) }
                }
                Catalogue.LINES -> row.obj("line").let { line ->
                    line.string("route_id")?.let { id ->
                        ObehyRow(line.lineName(), row.string("agency")) { open(ObehyScreen.Line(id, line.lineName())) }
                    }
                }
                Catalogue.VEHICLES -> row.string("vehicle_id")?.let { id ->
                    ObehyRow(row.obj("traits").string("fleet_number") ?: id, row.obj("line").lineName()) {
                        open(ObehyScreen.Vehicle(id))
                    }
                }
                Catalogue.ALERTS -> AlertRow(row, open)
                Catalogue.CIRCULATIONS -> Unit
            }
        }
    }
}

@Composable
private fun ObehyLine(
    model: AppModel,
    screen: ObehyScreen.Line,
    open: (ObehyScreen) -> Unit,
    showOnMap: (List<List<LatLng>>, List<Place>, String?) -> Unit,
) {
    var tab by remember { mutableStateOf(LinePanel.OVERVIEW) }
    var date by remember { mutableStateOf(today()) }
    val data = rememberObehy(screen.id, date, tab) {
        when (tab) {
            LinePanel.OVERVIEW -> ObehyApi.Passenger.line(screen.id, date, "shape")
            LinePanel.TIMETABLE -> ObehyApi.Passenger.lineTimetable(screen.id, date)
            LinePanel.TRIPS -> ObehyApi.Passenger.lineTrips(screen.id, date)
        }
    }
    ObehyList {
        item {
            FilterRail(LinePanel.entries, tab, {
                when (it) {
                    LinePanel.OVERVIEW -> kt("Line & map", "Linka a mapa")
                    LinePanel.TIMETABLE -> kt("Timetable", "Jízdní řád")
                    LinePanel.TRIPS -> kt("Services", "Spoje")
                }
            }) { tab = it }
            ChooseServiceDate(date) { date = it }
        }
        contentState(data, false)
        val record = data.data ?: return@ObehyList
        val line = record.obj("line")
        val lineColor = line.lineColorHex()
        when (tab) {
            LinePanel.OVERVIEW -> {
                item {
                    LineBadge(line)
                    record.string("agency")?.let { Text(it, color = primaryText) }
                    record.string("description")?.let { Text(it, color = secondaryText) }
                    span(record.string("runs_from"), record.string("runs_until"))?.let { Text(it, color = secondaryText) }
                }
                items(record.rows("patterns")) { pattern ->
                    val paths = ObehyApi.shape(pattern["shape"])
                    val stops = pattern.rows("stops")
                    val stopPlaces = model.obehyStopsFromRecords(stops)
                    ObehyRow(pattern.string("headsign") ?: screen.label, stops.mapNotNull { it.string("name") }.joinToString(" → "),
                        if (paths.isEmpty() && stopPlaces.size < 2) null else ({ showOnMap(paths, stopPlaces, lineColor) }))
                }
                items(record.rows("features")) { row -> row.localized("label")?.let { ObehyRow(it, null) } }
                items(record.rows("notes")) { row -> row.string("text")?.let { ObehyRow(it, row.string("label")) } }
            }
            LinePanel.TIMETABLE -> {
                for (direction in record.rows("directions")) {
                    item { Text(direction.string("headsign") ?: screen.label, color = primaryText, fontWeight = FontWeight.Bold) }
                    val stops = direction.rows("stops")
                    items(direction.rows("trips")) { trip ->
                        val times = trip["cells"].asList().orEmpty().mapIndexedNotNull { index, value ->
                            val cell = value.asMap() ?: return@mapIndexedNotNull null
                            val time = cell.time("departure") ?: cell.time("arrival") ?: return@mapIndexedNotNull null
                            stops.getOrNull(index)?.string("name")?.let { "$time $it" }
                        }
                        ObehyRow(trip.string("headsign") ?: screen.label, times.joinToString(" · "),
                            tripTarget(trip, date, screen.label)?.let { target -> { open(target) } })
                    }
                }
            }
            LinePanel.TRIPS -> items(record.rows("trips")) { trip ->
                TripRow(trip, date, screen.label, open)
            }
        }
    }
}

@Composable
private fun ObehyTrip(
    model: AppModel,
    screen: ObehyScreen.Trip,
    open: (ObehyScreen) -> Unit,
    showOnMap: (List<List<LatLng>>, List<Place>, String?) -> Unit,
) {
    var tab by remember { mutableStateOf(TripPanel.STOPS) }
    var from by remember { mutableStateOf<String?>(null) }
    var to by remember { mutableStateOf<String?>(null) }
    val overview = rememberObehy(screen.id, screen.date) { ObehyApi.Passenger.trip(screen.id, screen.date, "shape,run") }
    val extra = rememberObehy(screen, tab, from, to) {
        when (tab) {
            TripPanel.HISTORY -> ObehyApi.Passenger.history(screen.id, from = from, to = to)
            TripPanel.CIRCULATION -> ObehyApi.Passenger.circulation(screen.id, screen.date)
            TripPanel.ALERTS -> ObehyApi.Passenger.alerts(trip = screen.id)
            else -> emptyMap()
        }
    }
    var composition by remember(screen, tab, from) { mutableStateOf<ObehyApi.Response?>(null) }
    var gaveUp by remember(screen, tab, from) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val hasComposition = overview.data?.get("composition") == true
    LaunchedEffect(screen, tab, from, hasComposition) {
        if (tab != TripPanel.COMPOSITION || !hasComposition) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            repeat(20) {
                val response = optionalData("Obehy composition") { ObehyApi.Passenger.composition(screen.id, screen.date, from) }
                if (response == null) { gaveUp = true; return@repeatOnLifecycle }
                composition = response
                if (response.status !in listOf(202, 429) && response.json["status"] !in listOf("pending", "stale")) return@repeatOnLifecycle
                delay((response.retrySeconds ?: 3) * 1000)
            }
            gaveUp = true
        }
    }
    val data = overview.data
    val calls = data?.rows("calls").orEmpty()
    ObehyList {
        if (data != null) item {
            Surface(color = interfaceSurface, shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LineBadge(data.obj("line"))
                        data.string("headsign")?.let { Text(it, color = primaryText, fontSize = KType.headline, fontWeight = FontWeight.Bold) }
                    }
                    val realtime = data.obj("realtime")
                    val delay = realtime["delay_min"].int()
                    val stale = realtime["stale"] == true
                    val note = if (realtime.isEmpty()) transitRealtimeLabel(TransitRealtimeKind.SCHEDULED) else listOfNotNull(
                        if (stale) transitRealtimeLabel(TransitRealtimeKind.STALE) else transitRealtimeLabel(TransitRealtimeKind.ESTIMATED),
                        delay?.let(::transitDelay), realtime.time("updated_at"),
                    ).joinToString(" · ")
                    Text(note, color = secondaryText, fontSize = KType.footnote)
                    val paths = remember(data) { ObehyApi.shape(data["shape"]) }
                    val stopPlaces = model.obehyStopsFromRecords(calls)
                    val lineColor = data.obj("line").lineColorHex()
                    if (paths.isNotEmpty() || stopPlaces.size >= 2) {
                        OutlinedButton({ showOnMap(paths, stopPlaces, lineColor) }, Modifier.fillMaxWidth()) { Text(kt("See on map", "Zobrazit na mapě"), color = primaryText) }
                    }
                }
            }
        }
        item {
            FilterRail(TripPanel.entries, tab, {
                when (it) {
                    TripPanel.STOPS -> kt("Stops", "Zastávky")
                    TripPanel.COMPOSITION -> kt("Composition", "Řazení")
                    TripPanel.CIRCULATION -> kt("Circulation", "Oběh")
                    TripPanel.HISTORY -> kt("History", "Historie")
                    TripPanel.ALERTS -> kt("Alerts", "Výluky")
                }
            }) { tab = it; from = null; to = null }
        }
        contentState(overview, false)
        if (data == null) return@ObehyList
        when (tab) {
            TripPanel.STOPS -> {
                itemsIndexed(calls) { index, call ->
                    val time = call.time("estimated_departure") ?: call.time("estimated_arrival")
                        ?: call.time("scheduled_departure") ?: call.time("scheduled_arrival")
                    val info = listOfNotNull(
                        call.string("platform")?.let { kt("Platform $it", "Nástupiště $it") },
                        if ("request_stop" in call["flags"].asList().orEmpty()) kt("On request", "Na znamení") else null,
                        call["delay_min"].int()?.let(::transitDelay)
                    )
                    val terminal = index == 0 || index == calls.lastIndex
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(time ?: "—", Modifier.widthIn(min = 52.dp), color = primaryText,
                            fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold)
                        Box(Modifier.size(12.dp), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(if (terminal) 12.dp else 7.dp)
                                .background(if (terminal) interfaceAccent else secondaryText, CircleShape))
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(call.string("name").orEmpty(), color = primaryText,
                                fontWeight = if (terminal) FontWeight.Bold else FontWeight.Medium)
                            if (info.isNotEmpty()) Text(info.joinToString(" · "), color = secondaryText, fontSize = KType.caption)
                        }
                    }
                }
                items(data.rows("vehicles")) { row ->
                    row.string("vehicle_id")?.let { id -> ObehyRow(kt("Vehicle", "Vozidlo"), row.time("last_seen")) {
                        open(ObehyScreen.Vehicle(id))
                    } }
                }
                items(data.rows("links")) { row ->
                    val journey = row.obj("journey")
                    val key = journey.string("key")
                    val ns = journey.string("namespace")
                    if (key != null && ns != null) ObehyRow(kt("Related service", "Navazující spoj"), row.string("kind")) {
                        open(ObehyScreen.TripKey(ns, key, screen.date))
                    }
                }
                items(data.rows("connections")) { row ->
                    val label = listOfNotNull(row.string("line"), row.string("destination")).joinToString(" · ")
                    if (label.isNotBlank()) ObehyRow(label, row.string("note"),
                        tripTarget(row.obj("trip"), screen.date, label)?.let { target -> { open(target) } })
                }
                items(data.rows("features")) { row -> row.localized("label")?.let { ObehyRow(it, null) } }
                items(data.obj("notes")["long"].asList().orEmpty().filterIsInstance<String>()) { ObehyRow(it, null) }
            }
            TripPanel.COMPOSITION -> {
                if (!hasComposition) item { Text(kt("Composition is unavailable for this service.", "Pro tento spoj nejsou dostupná data o řazení."), color = secondaryText) }
                else {
                    item {
                        ObehyCallPicker(kt("From stop", "Od zastávky"), calls, from) { from = it }
                        if (gaveUp || composition == null || composition?.status == 202) Text(
                            if (gaveUp) kt("No newer composition report.", "Novější údaje o řazení nejsou dostupné.")
                            else kt("Waiting for composition…", "Čekám na údaje o řazení…"), color = secondaryText)
                    }
                    val units = composition?.json?.rows("units").orEmpty()
                    items(units) { unit ->
                        ObehyRow(listOfNotNull(unit.string("coach_number"), unit.string("vehicle_type") ?: unit.localized("label")).joinToString(" · "),
                            unit.rows("features").mapNotNull { it.localized("label") ?: it.string("text") }.joinToString(" · "))
                    }
                }
            }
            TripPanel.CIRCULATION -> {
                contentState(extra, extra.data?.rows("observed").isNullOrEmpty() && extra.data?.obj("planned").isNullOrEmpty())
                for (observed in extra.data?.rows("observed").orEmpty()) {
                    item { Text(kt("Observed", "Pozorovaný oběh"), color = interfaceAccentText) }
                    items(observed.rows("journeys")) { row -> TripRow(row, screen.date, screen.label, open) }
                }
                extra.data?.obj("planned")?.rows("trips")?.takeIf { it.isNotEmpty() }?.let { planned ->
                    item { Text(kt("Planned", "Plánovaný oběh"), color = interfaceAccentText) }
                    items(planned) { row -> TripRow(row, screen.date, screen.label, open) }
                }
            }
            TripPanel.HISTORY -> {
                item {
                    Text(kt("Observed history", "Historie skutečných jízd"), color = interfaceAccentText)
                    ObehyCallPicker(kt("From stop", "Od zastávky"), calls, from) { from = it }
                    ObehyCallPicker(kt("To stop", "Do zastávky"), calls, to) { to = it }
                    val history = extra.data
                    if (history != null) {
                        val segment = history.obj("segment")
                        val days = history.rows("days").size
                        Text(listOfNotNull(span(history.string("since"), history.string("until")),
                            kt("$days recorded days", "Zaznamenaných dní: $days"),
                            segment["median_delay_min"].int()?.let { kt("Median $it min", "Medián $it min") },
                            segment["runs"].int()?.let { kt("Samples: $it", "Počet jízd: $it") }).joinToString(" · "), color = secondaryText)
                    }
                }
                contentState(extra, extra.data?.rows("days").isNullOrEmpty())
                items(extra.data?.rows("days").orEmpty()) { row ->
                    TripRow(row, screen.date, row.string("service_date") ?: screen.label, open)
                }
            }
            TripPanel.ALERTS -> {
                val alerts = (data.rows("alerts") + extra.data?.rows("alerts").orEmpty()).distinctBy { it.string("alert_id") }
                if (alerts.isEmpty()) contentState(extra, true)
                items(alerts) { AlertRow(it, open) }
            }
        }
    }
}

@Composable
private fun ObehyResolvedTrip(screen: ObehyScreen.TripKey, open: (ObehyScreen) -> Unit) {
    val result = rememberObehy(screen) { ObehyApi.Passenger.tripByKey(screen.namespace, screen.id, screen.date) }
    ObehyList {
        contentState(result, false)
        result.data?.let { item { TripRow(it, screen.date, it.obj("line").lineName(), open) } }
    }
}

@Composable
private fun ObehyVehicleDetails(
    model: AppModel,
    screen: ObehyScreen.Vehicle,
    open: (ObehyScreen) -> Unit,
    close: () -> Unit,
) {
    val current = model.liveTransitVehicles.firstOrNull { it.id == screen.id } ?: screen.current
    val transitous = current?.source?.startsWith("transitous-") == true
    val estimated = current?.source?.endsWith("-tt") == true
    val report = if (transitous) ObehyLoad(emptyMap(), true) else rememberObehy(screen.id) { ObehyApi.Passenger.vehicle(screen.id) }
    var history by remember(screen.id) { mutableStateOf(false) }
    val days = if (history) rememberObehy(screen.id) { ObehyApi.Passenger.vehicleDays(screen.id) } else ObehyLoad()
    val row = report.data?.obj("vehicle").orEmpty()
    val registry = report.data?.obj("registry").orEmpty()
    val lineObj = row.obj("line")
    val active = if (transitous) null else tripTarget(row, current?.serviceDate ?: today(), lineObj.lineName())
        ?: current?.let { vehicle -> vehicle.tripId?.let { ObehyScreen.Trip(it, vehicle.serviceDate ?: today(), vehicle.headsign ?: vehicle.line.orEmpty()) } }
    val fleetTitle = registry.string("public_label") ?: row.obj("traits").string("fleet_number") ?: kt("Vehicle", "Vozidlo")
    val headsign = row.string("headsign") ?: current?.headsign
    val delayMin = current?.delay ?: row["delay_min"].int()
    val last = current?.let { Fmt.time(Date(it.reportedAt)) } ?: row.time("position_at")
    val lineLeg = if (lineObj.isNotEmpty()) {
        TransitLeg(false, lineObj.string("mode").orEmpty(), lineObj.string("short_name").orEmpty(),
            Transitous.hex(lineObj["color"]), Transitous.hex(lineObj["text_color"]))
    } else current?.let { v ->
        TransitLeg(false, v.mode, v.line.orEmpty())
    }
    val provider = if (transitous) TransitProviderId.TRANSITOUS else TransitProviderId.OBEHY_API
    var expanded by remember(screen.id) { mutableStateOf(false) }
    val showingSelected = model.selectedLiveVehicle?.id == screen.id
    ObehyList(provider) {
        item {
            Surface(
                color = interfaceSurface,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(listOfNotNull(
                        if (transitous) "Transitous" else "Oběhy.cz",
                        when {
                            estimated -> kt("Timetable estimate", "Odhad podle jízdního řádu")
                            transitous -> kt("Realtime estimate", "Odhad podle zpoždění")
                            last != null -> kt("Last position", "Poslední poloha")
                            else -> null
                        }, last).joinToString(" · "), fontSize = KType.caption, color = secondaryText,
                        fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        lineLeg?.let { LineChip(it) }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                headsign ?: fleetTitle,
                                color = primaryText,
                                fontSize = KType.headline,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                            )
                            if (!transitous && headsign != null && fleetTitle != headsign) {
                                Text(fleetTitle, color = secondaryText, fontSize = KType.caption)
                            }
                        }
                        delayMin?.let { d ->
                            val late = d > 0
                            val badgeBg = if (late) Vela.closed.copy(alpha = 0.16f) else Color(0xFF16A34A).copy(alpha = 0.16f)
                            val badgeInk = if (late) Vela.closed else Color(0xFF16A34A)
                            Surface(color = badgeBg, shape = CircleShape) {
                                Text(
                                    if (d == 0) kt("On time", "Na čas") else transitDelay(d),
                                    Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    color = badgeInk,
                                    fontSize = KType.caption,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (showingSelected && model.activeObehyLineShape.isNotEmpty()) {
                            Button(
                                onClick = {
                                    val paths = model.activeObehyLineShape
                                    val stops = model.activeObehyStops
                                    val color = model.activeObehyColor
                                    close()
                                    model.showObehyRouteOnMap(paths, stops, color, frameRoute = true, vehicle = current)
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = interfaceChip, contentColor = primaryText),
                                contentPadding = PaddingValues(10.dp),
                            ) { Text(kt("Show route", "Ukázat trasu")) }
                        }
                        active?.let {
                            OutlinedButton(
                                onClick = { open(it) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(16.dp),
                                contentPadding = PaddingValues(10.dp),
                            ) { Text(kt("Service & stops", "Spoj a zastávky"), color = interfaceAccentText) }
                        }
                    }
                }
            }
        }
        if (showingSelected && model.activeObehyStops.isNotEmpty()) {
            val stops = model.activeObehyStops
            item {
                TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (expanded) kt("Hide stops", "Skrýt zastávky") else kt("Stops", "Zastávky") + " · " + stops.size,
                        color = interfaceAccentText, fontWeight = FontWeight.Bold)
                }
            }
            val displayed = if (expanded || stops.size <= 3) stops else listOf(stops.first(), stops.last())
            items(displayed) { stop ->
                ObehyRow(stop.name, current?.position?.let { Fmt.distance(it.distanceTo(stop.location)) }) {
                    val paths = model.activeObehyLineShape
                    val color = model.activeObehyColor
                    close()
                    model.showObehyRouteOnMap(paths, stops, color, frameRoute = false, vehicle = current)
                    model.showTransitStop(stop, keepObehyLine = true)
                    model.frame(listOf(stop.location), bottomFraction = .4f, top = 110, singlePointZoom = 16.0)
                }
            }
        }
        if (transitous) return@ObehyList
        contentState(report, false)
        val attrs = report.data?.rows("attributes").orEmpty()
        if (attrs.isNotEmpty()) {
            item { Text(kt("Vehicle details", "Parametry vozidla"), color = secondaryText, fontSize = KType.footnote, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp)) }
            items(attrs) { attribute ->
                ObehyRow(attribute.localized("label") ?: attribute.string("attribute").orEmpty(), attribute.string("value"))
            }
        }
        items(report.data?.rows("reports").orEmpty()) { source ->
            ObehyRow(source.localized("label") ?: source.string("source").orEmpty(), source.time("last_seen"))
        }
        item {
            OutlinedButton(onClick = { history = !history }, modifier = Modifier.fillMaxWidth()) {
                Text(if (history) kt("Hide history", "Skrýt historii") else kt("Operating history", "Historie provozu"),
                    color = interfaceAccentText)
            }
        }
        if (!history) return@ObehyList
        contentState(days, days.data?.rows("days").isNullOrEmpty())
        for (day in days.data?.rows("days").orEmpty()) {
            val date = day.string("service_date") ?: continue
            item { Text(date, color = secondaryText, fontSize = KType.caption, fontWeight = FontWeight.SemiBold) }
            items(day.rows("chains").flatMap { it.rows("journeys") }) { TripRow(it, date, kt("Service", "Spoj"), open) }
        }
    }
}

@Composable
private fun ObehyCirculations(open: (ObehyScreen) -> Unit) {
    var date by remember { mutableStateOf(today()) }
    var source by remember { mutableStateOf<String?>(null) }
    var agency by remember { mutableStateOf<String?>(null) }
    var route by remember { mutableStateOf<String?>(null) }
    val scopes = rememberObehy(date, source) { ObehyApi.Passenger.circulationScopes(source, date) }
    val runs = rememberObehy(date, source, agency, route) {
        source?.let { ObehyApi.Passenger.circulations(it, date, agencyId = agency, routeId = route) } ?: emptyMap()
    }
    ObehyList {
        item { ChooseServiceDate(date) { date = it } }
        contentState(scopes, false)
        item {
            val scope = scopes.data
            val sources = scope?.rows("sources").orEmpty()
            val ids = sources.mapNotNull { it.string("source") }
            if (ids.isNotEmpty()) FilterRail(ids, source, { id ->
                sources.firstOrNull { it.string("source") == id }?.localized("label") ?: id
            }) { source = it; agency = null; route = null }
            val agencies = scope?.rows("agencies").orEmpty()
            val agencyIds = agencies.mapNotNull { it["agency_ids"].asList()?.firstOrNull() as? String }.distinct()
            if (source != null && agencyIds.isNotEmpty()) FilterRail(listOf(null) + agencyIds, agency, { id ->
                if (id == null) kt("All operators", "Všichni dopravci")
                else agencies.firstOrNull { id in it["agency_ids"].asList().orEmpty() }?.string("name") ?: id
            }) { agency = it }
            val lines = scope?.rows("routes").orEmpty().map { it.obj("line") }
            val lineIds = lines.mapNotNull { it.string("route_id") }.distinct()
            if (source != null && lineIds.isNotEmpty()) FilterRail(listOf(null) + lineIds, route, { id ->
                if (id == null) kt("All lines", "Všechny linky") else lines.firstOrNull { it.string("route_id") == id }?.lineName().orEmpty()
            }) { route = it }
        }
        if (source != null) {
            val rows = runs.data?.rows("rows").orEmpty()
            contentState(runs, rows.isEmpty())
            for (row in rows) {
                item {
                    val id = row.string("vehicle_id")
                    ObehyRow(row.string("display_name") ?: id.orEmpty(), null, id?.let { { open(ObehyScreen.Vehicle(it)) } })
                }
                items(row.rows("chains").flatMap { it.rows("journeys") }) {
                    TripRow(it, date, kt("Service", "Spoj"), open)
                }
            }
        }
    }
}

@Composable
private fun ObehyAlertDetails(screen: ObehyScreen.Alert) {
    val context = LocalContext.current
    val status = rememberObehy(screen.id) { ObehyApi.Passenger.alert(screen.id) }
    val alert = status.data?.let { it["alert"].asMap() ?: it }
    ObehyList {
        contentState(status, false)
        alert?.let { row ->
            item {
                Text(row.localized("header") ?: kt("Service alert", "Výluka"), color = primaryText,
                    fontSize = KType.title3, fontWeight = FontWeight.Bold)
                row.localized("description")?.let { Text(it, color = secondaryText) }
                row.localized("url")?.takeIf { it.startsWith("https://") }?.let { url ->
                    OutlinedButton({ context.open(url) }) { Text(kt("Provider information", "Informace dopravce")) }
                }
            }
            items(row.rows("periods")) {
                span(it.string("start"), it.string("end"))?.let { validity -> ObehyRow(validity, null) }
            }
        }
    }
}

@Composable
private fun ChooseServiceDate(date: String, change: (String) -> Unit) {
    val context = LocalContext.current
    OutlinedButton({
        val selected = runCatching { LocalDate.parse(date) }.getOrDefault(LocalDate.now())
        android.app.DatePickerDialog(context, { _, y, m, d -> change(LocalDate.of(y, m + 1, d).toString()) },
            selected.year, selected.monthValue - 1, selected.dayOfMonth).show()
    }) { Text(date) }
}

@Composable
private fun ObehyCallPicker(label: String, calls: List<ObehyRecord>, value: String?, change: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = secondaryText)
        TextButton({ open = true }) { Text(calls.firstOrNull { it.string("location_id") == value }?.string("name") ?: kt("Any", "Libovolná")) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text(kt("Any", "Libovolná")) }, onClick = { change(null); open = false })
            for (call in calls) {
                val id = call.string("location_id") ?: continue
                DropdownMenuItem(text = { Text(call.string("name").orEmpty()) }, onClick = { change(id); open = false })
            }
        }
    }
}

@Composable
private fun <T> FilterRail(options: List<T>, selected: T?, label: (T) -> String, choose: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (option in options) {
            val active = option == selected
            Surface(onClick = { choose(option) }, shape = CircleShape,
                color = if (active) interfaceTonal else interfaceSurface) {
                Text(label(option), Modifier.padding(horizontal = 15.dp, vertical = 11.dp),
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) interfaceAccentText else secondaryText, maxLines = 1)
            }
        }
    }
}

@Composable
private fun LineBadge(line: ObehyRecord) {
    if (line.isNotEmpty()) LineChip(TransitLeg(false, line.string("mode").orEmpty(), line.string("short_name").orEmpty(),
        Transitous.hex(line["color"]), Transitous.hex(line["text_color"])))
}

@Composable
private fun ObehyList(provider: TransitProviderId = TransitProviderId.OBEHY_API, content: LazyListScope.() -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        content()
        item { TransitSourceFooter(provider) }
    }
}

@Composable
private fun ObehyRow(title: String, subtitle: String?, onClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(15.dp)
    val content: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (title.isNotBlank()) Text(title, color = primaryText, fontWeight = FontWeight.SemiBold)
                if (!subtitle.isNullOrBlank()) Text(subtitle, color = secondaryText, fontSize = KType.caption)
            }
            if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
        }
    }
    if (onClick == null) Surface(shape = shape, color = interfaceSurface, content = content)
    else Surface(onClick = onClick, shape = shape, color = interfaceSurface, content = content)
}

@Composable
private fun TripRow(row: ObehyRecord, date: String, label: String, open: (ObehyScreen) -> Unit) {
    val route = row.string("headsign") ?: span(row.string("origin"), row.string("destination")) ?: label
    val trip = tripTarget(row, date, route)
    val time = span(row.time("first_departure") ?: row.time("departure"), row.time("last_arrival") ?: row.time("arrival"))
        ?: row.string("service_date")
    val journey = row.obj("journey")
    val namespace = journey.string("namespace")
    val key = journey.string("key")
    val target = trip ?: if (namespace != null && key != null) ObehyScreen.TripKey(namespace, key, row.string("service_date") ?: date) else null
    ObehyRow(route, time, target?.let { { open(it) } })
}

@Composable
private fun AlertRow(alert: ObehyRecord, open: (ObehyScreen) -> Unit) {
    val id = alert.string("alert_id")
    ObehyRow(alert.localized("header") ?: kt("Service alert", "Výluka"), alert.string("effect"),
        id?.let { { open(ObehyScreen.Alert(it)) } })
}

private data class ObehyLoad(val data: ObehyRecord? = null, val finished: Boolean = false, val retry: () -> Unit = {})

@Composable
private fun rememberObehy(vararg keys: Any?, load: suspend () -> ObehyRecord): ObehyLoad {
    var attempt by remember { mutableIntStateOf(0) }
    val current by produceState(ObehyLoad(), keys.toList(), attempt) {
        value = ObehyLoad(retry = { attempt++ })
        value = ObehyLoad(optionalData("Obehy") { load() }, true, retry = { attempt++ })
    }
    return current
}

private fun LazyListScope.contentState(result: ObehyLoad, empty: Boolean) {
    when {
        !result.finished -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        result.data == null -> item {
            Text(kt("The source is unavailable.", "Zdroj dat neodpovídá."), color = secondaryText)
            TextButton(result.retry) { Text(kt("Retry", "Opakovat")) }
        }
        empty -> item { Text(kt("No data for this selection.", "Pro tento výběr nejsou data."), color = secondaryText) }
    }
}

private fun today() = LocalDate.now(ZoneId.of("Europe/Prague")).toString()
private fun ObehyRecord.obj(key: String) = this[key].asMap().orEmpty()
private fun ObehyRecord.rows(key: String) = this[key].asMaps().orEmpty()
private fun ObehyRecord.string(key: String) = (this[key] as? String)?.takeIf(String::isNotBlank)
private fun ObehyRecord.localized(key: String) = (this[key] as? String) ?: obj(key).let { kt(it.string("en").orEmpty(), it.string("cs").orEmpty()).ifBlank { it.string("en") ?: it.string("cs") } }
private fun ObehyRecord.time(key: String) = Transitous.date(this[key])?.let { Fmt.time(Date(it)) }
private fun ObehyRecord.lineName() = listOfNotNull(string("short_name"), string("long_name")).distinct().joinToString(" · ")
private fun ObehyRecord.lineColorHex(): String? {
    Transitous.hex(this["color"])?.let { return String.format("#%06X", it and 0xFFFFFF) }
    return string("mode")?.let { String.format("#%06X", TransitLeg(false, it).mapColor and 0xFFFFFF) }
}
private fun span(a: String?, b: String?) = listOfNotNull(a, b).joinToString(" – ").takeIf(String::isNotBlank)
private fun tripTarget(row: ObehyRecord, date: String, label: String) =
    row.string("trip_id")?.let { ObehyScreen.Trip(it, row.string("service_date") ?: date, label.ifBlank { kt("Service", "Spoj") }) }


@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TransitTapSheet(stop: Place, vehicle: ObehyVehicle, dismiss: () -> Unit,
                             onStop: () -> Unit, onVehicle: () -> Unit) {
    val expressive = isM3Expressive()
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = interfaceSheet,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp).padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(kt("On the map", "Na mapě"), color = primaryText, fontSize = KType.headline,
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
            for (ride in listOf(true, false)) {
                val shape = if (expressive) RoundedCornerShape(22.dp)
                else if (ride) RoundedCornerShape(24.dp, 24.dp, 6.dp, 6.dp)
                else RoundedCornerShape(6.dp, 6.dp, 24.dp, 24.dp)
                Surface(
                    onClick = if (ride) onVehicle else onStop,
                    color = interfaceSurface,
                    shape = shape,
                    border = if (expressive) androidx.compose.foundation.BorderStroke(0.9.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)) else null,
                ) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (expressive) {
                            M3IconBadge(
                                icon = if (ride) Icons.Filled.DirectionsTransit else Icons.Filled.Place,
                                colorHex = if (ride) 0x7C3AED else 0x2563EB,
                                size = 44.dp,
                                iconSize = 22.dp,
                            )
                        } else {
                            Box(Modifier.size(44.dp).background(interfaceTonal, CircleShape), contentAlignment = Alignment.Center) {
                                Icon(if (ride) Icons.Filled.DirectionsTransit else Icons.Filled.Place, null, tint = interfaceAccentText)
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            val label = if (ride) kt("Live vehicle", "Živé vozidlo") else kt("Stop", "Zastávka")
                            Text(label, fontSize = KType.caption, color = secondaryText)
                            Text(if (ride) listOfNotNull(vehicle.line, vehicle.headsign).joinToString(" · ").ifBlank { vehicle.mode }
                                else stop.name, color = primaryText, fontSize = KType.callout, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
                    }
                }
            }
        }
    }
}
