package app.kite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsTransit
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.delay

@Composable
internal fun NearbyDepartures(model: AppModel, height: Dp, close: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val preferred = AppSettings.czechTransitSource
    val center = model.viewport.first
    val fix = model.userLatLng
    val anchor = model.nearbyDeparturesAnchor
    var detent by remember { mutableStateOf(SheetDetent.HALF) }
    var tab by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var departures by remember(anchor, preferred, retry) { mutableStateOf<List<Transitous.Departure>?>(null) }
    var stops by remember(anchor, preferred, retry) { mutableStateOf<List<Transitous.Stop>?>(null) }
    var loaded by remember(anchor, preferred, tab, retry) { mutableStateOf(false) }
    var stale by remember(anchor, preferred, tab, retry) { mutableStateOf(false) }

    LaunchedEffect(fix) {
        if (model.nearbyDeparturesAnchor == null && fix != null) model.nearbyDeparturesAnchor = fix
    }
    LaunchedEffect(anchor, preferred, tab, retry) {
        val point = anchor ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (tab == 0) {
                while (true) {
                    val result = optionalData("Nearby departures") { TransitRouter.nearbyDepartures(point, 900, preferred) }
                    stale = result == null && departures != null
                    if (result != null) departures = result
                    loaded = true
                    delay(30_000)
                }
            } else {
                val area = OutdoorData.bounds(point, 900.0)
                for (client in TransitRouter.nearbyMotis(point, preferred)) {
                    val result = optionalData("Nearby stops") { client.stops(area, grouped = true) } ?: continue
                    stops = result.filter { it.at.distanceTo(point) <= 900 }
                        .sortedBy { it.at.distanceTo(point) }.distinctBy { it.parentId ?: it.id }
                    if (stops.orEmpty().isNotEmpty()) break
                }
                loaded = true
            }
        }
    }

    BottomSheet(detent, { detent = it }, height, peekHeight = minOf(184.dp, height * 0.39f),
        opaque = true, halfFraction = 0.52f, fullFraction = 0.91f, edgeToEdge = true, onDismiss = close,
        detentAnimationMillis = if (AppSettings.reducedMotion) 0 else MAP_CARD_MOTION_MS,
        header = {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(kt("Nearby departures", "Odjezdy v okolí"), Modifier.weight(1f),
                        color = primaryText, fontSize = KType.title3, fontWeight = FontWeight.Bold)
                    IconButton(close) { Icon(Icons.Filled.Close, kt("Close", "Zavřít"), tint = primaryText) }
                }
                val awayFromMap = anchor == null || center.distanceTo(anchor) > 160
                val awayFromLocation = fix != null && (anchor == null || fix.distanceTo(anchor) > 160)
                if (awayFromMap || awayFromLocation) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (awayFromMap) TextButton({ model.nearbyDeparturesAnchor = center }) {
                        Text(kt("Search here", "Hledat zde"))
                    }
                    if (awayFromLocation) TextButton({ model.nearbyDeparturesAnchor = fix }) {
                        Text(kt("My location", "Moje poloha"))
                    }
                }
                Segmented(listOf(0, 1), tab, {
                    if (it == 0) kt("All departures", "Všechny odjezdy") else kt("Stops", "Zastávky")
                }) { tab = it }
            }
        },
    ) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(),
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val empty = if (tab == 0) departures.isNullOrEmpty() else stops.isNullOrEmpty()
            if (anchor == null || !loaded || empty) item {
                val unavailable = loaded && if (tab == 0) departures == null else stops == null
                Text(when {
                    anchor == null -> kt("Waiting for your location. You can also search the map.", "Čekám na polohu. Hledat lze i na mapě.")
                    !loaded -> kt("Loading transit data…", "Načítám data veřejné dopravy…")
                    unavailable -> kt("The source is unavailable.", "Zdroj dat neodpovídá.")
                    tab == 0 -> kt("No departures within 900 m.", "V okruhu 900 m nejsou žádné odjezdy.")
                    else -> kt("No stops within 900 m.", "V okruhu 900 m nejsou žádné zastávky.")
                }, color = secondaryText)
                if (unavailable) TextButton({ retry++ }) { Text(kt("Retry", "Opakovat")) }
            }
            if (tab == 0) {
                items(departures.orEmpty()) { departure ->
                    DepartureRow(departure, if (model.isGuiding) null else ({
                        close()
                        model.previewDeparture(it)
                    }), showStop = true)
                }
                departures?.firstOrNull()?.let { departure ->
                    item {
                        if (stale) Text(kt("Last known departures", "Poslední známé odjezdy"), color = secondaryText)
                        TransitSourceFooter(departure.provider, TransitRouter.prefersObehy(preferred) &&
                            anchor != null && CzechGeography.isInCzechia(anchor) && departure.provider == TransitProviderId.TRANSITOUS)
                    }
                }
            } else items(stops.orEmpty(), key = { it.id }) { stop ->
                Surface(onClick = { model.showTransitStop(stop.asPlace(grouped = true)) },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp), color = interfaceSurface) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.DirectionsTransit, null, tint = interfaceAccentText)
                        Text(stop.name, Modifier.weight(1f), color = primaryText, fontWeight = FontWeight.SemiBold)
                        if (anchor != null) {
                            Icon(Icons.Filled.LocationOn, null, tint = secondaryText)
                            Text(Fmt.distance(stop.at.distanceTo(anchor)), color = secondaryText, fontSize = KType.caption)
                        }
                    }
                }
            }
        }
    }
}
@Composable
fun DeparturePreview(model: AppModel, trip: app.kite.core.TransitTrip, showMapbox: Boolean) {
    val ride = trip.rides.firstOrNull() ?: return
    val live = model.transitLive[ride.tripId]
    androidx.activity.compose.BackHandler { model.closeDeparturePreview() }
    Box(Modifier.fillMaxSize().systemBarsPadding()) {
        if (showMapbox) MapboxAttribution(Modifier.align(Alignment.TopEnd).padding(10.dp))
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp)
            .background(app.kite.interfaceSheet, androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                LineChip(ride)
                Text(ride.headsign ?: ride.toName, Modifier.weight(1f), color = primaryText)
                TextButton({ model.closeDeparturePreview() }) { Text(localizeLabel("Done")) }
            }
            Text(when {
                live?.cancelled == true -> "This service is cancelled"
                live?.position != null && live.gps -> "Live vehicle position"
                live?.position != null -> "Estimated from live times"
                model.departureEstimate != null -> "Estimated from the timetable"
                else -> "Scheduled route"
            }, color = secondaryText)
            ride.calls.firstOrNull()?.let { first ->
                val from = first.name
                val to = ride.calls.last().name
                Text("$from → $to", color = primaryText)
            }
        }
    }
}
