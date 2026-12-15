package app.kite

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import app.kite.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withPermit
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import kotlin.math.*

/** The dock's pages. */
enum class AppTab { MAP, SAVED, PLANNING, SETTINGS }

/** Which of your places the "pick a place" sheet is choosing. */
enum class PickKind { HOME, WORK, SHORTCUT, SAVED }

enum class SheetDetent { PEEK, HALF, FULL }

internal fun browseDetentAfterMapGesture(
    current: SheetDetent,
    hasSelected: Boolean,
    hasResults: Boolean,
): SheetDetent = when {
    hasSelected && current == SheetDetent.HALF -> SheetDetent.PEEK
    !hasSelected && hasResults && current != SheetDetent.PEEK -> SheetDetent.PEEK
    else -> current
}

enum class SortMode(val en: String, val cs: String) {
    RELEVANCE("Relevance", "Relevance"),
    DISTANCE("Distance", "Vzdálenost"),
    RATING("Rating", "Hodnocení"),
    PRICE_LOW("Price: low to high", "Cena: od nejlevnější"),
    PRICE_HIGH("Price: high to low", "Cena: od nejdražší");

    val label: String get() = kt(en, cs)
}

/** What a home-screen shortcut asked the app to do once it's open. */
enum class LaunchKind { HOME, WORK, CAR }

data class Category(val label: String, val icon: ImageVector, val query: String) {
    companion object {
        /** British words where units are British: petrol, supermarkets, chemists, cash machines. */
        val all: List<Category> get() = if (Fmt.yards) british else american

        val british = listOf(
            Category("Restaurants", Icons.Filled.Restaurant, "restaurants"),
            Category("Coffee", Icons.Filled.LocalCafe, "coffee"),
            Category("Drinking water", Icons.Filled.WaterDrop, "drinking water"),
            Category("Petrol", Icons.Filled.LocalGasStation, "petrol station"),
            Category("Supermarkets", Icons.Filled.ShoppingCart, "supermarket"),
            Category("Pubs", Icons.Filled.SportsBar, "pub"),
            Category("Hotels", Icons.Filled.Hotel, "hotels"),
            Category("Parking", Icons.Filled.LocalParking, "car park"),
            Category("EV charging", Icons.Filled.EvStation, "ev charging station"),
            Category("Chemists", Icons.Filled.LocalPharmacy, "pharmacy"),
            Category("Cash machines", Icons.Filled.LocalAtm, "atm"),
        )
        val american = listOf(
            Category("Restaurants", Icons.Filled.Restaurant, "restaurants"),
            Category("Coffee", Icons.Filled.LocalCafe, "coffee"),
            Category("Drinking water", Icons.Filled.WaterDrop, "drinking water"),
            Category("Gas", Icons.Filled.LocalGasStation, "gas stations"),
            Category("Groceries", Icons.Filled.ShoppingCart, "grocery stores"),
            Category("Hotels", Icons.Filled.Hotel, "hotels"),
            Category("Parking", Icons.Filled.LocalParking, "parking"),
            Category("Pharmacies", Icons.Filled.LocalPharmacy, "pharmacy"),
            Category("ATMs", Icons.Filled.LocalAtm, "atm"),
        )
    }
}

internal sealed interface RoadStart {
    data object WaitForLocation : RoadStart
    data object FindRoute : RoadStart
    data class ConnectToPlan(val destination: Place, val stops: List<Place>) : RoadStart
    data class Follow(val route: Route) : RoadStart
}

/** Directions to one place: routes for every mode, the one picked, and where from. */
data class DirectionsState(
    val destination: Place,
    /** True when the trip goes from the place back to you. */
    val reversed: Boolean = false,
    val mode: TravelMode,
    val routes: Map<TravelMode, List<Route>> = emptyMap(),
    val loading: Set<TravelMode> = emptySet(),
    val errors: Map<TravelMode, String> = emptyMap(),
    val selected: Int = 0,
    /** Places to stop at on the way, in order. */
    val stops: List<Place> = emptyList(),
    /** True after the user ran Smart Optimize Order; resets when stops change. */
    val stopsOptimized: Boolean = false,
    /** The Transit tab is showing (its trips come from Transitous, not the road routers). */
    val transit: Boolean = false,
    val trips: List<TransitTrip>? = null,
    val tripsError: String? = null,
    val recommendedWalk: Route? = null,
    /** Null for "leave now". */
    val transitTime: Long? = null,
    val arriveBy: Boolean = false,
    /** Planned departure/arrival time for road modes (null = leave now). */
    val roadTimeMillis: Long? = null,
    val roadArriveBy: Boolean = false,
    val trip: Int = 0,
    val start: Place? = null,
    val useCurrentOrigin: Boolean = true,
    /** Spots on roads tapped to avoid, with the roads' names. */
    val avoid: List<LatLng> = emptyList(),
    val avoidNames: List<String> = emptyList(),
    /** The driving routes from before avoiding a road, for Undo. */
    val beforeAvoid: List<Route>? = null,
    /** The place as first picked, while the trip goes to its main entrance or a car park instead. */
    val original: Place? = null,
    /** What the trip ends at instead of the place itself: "Main entrance", or the car park's name. */
    val endNote: String? = null,
    val startRequested: Boolean = false,
    val waitingForLocation: Boolean = false,
    val preferredTransitLines: List<String> = emptyList(),
    val walkingEntrance: LatLng? = null,
    val drivingEntrance: ArrivalHelp.DrivingEntrance? = null,
    val useRawDestination: Boolean = false,
    /** Opt-in smart entrance lookup for the active mode (WALK/DRIVE); false keeps routing fast & normal. */
    val smartEntranceEnabled: Boolean = false,
    /** True while the smart entrance lookup is in flight after tapping the opt-in pill. */
    val smartEntranceSearching: Boolean = false,
    /** True when the opt-in lookup finished without finding a better entrance. */
    val smartEntranceNotFound: Boolean = false,
    val tollStatus: Map<String, Boolean> = emptyMap(),
    val routeOrigins: Map<TravelMode, LatLng> = emptyMap(),
    // Set only by a successful navigation request from a live origin, never by a route preview.
    val readyToStartRouteId: String? = null,
    val transitOptions: TransitOptions = TransitOptions(),
    val transitEarlier: String? = null,
    val transitLater: String? = null,
    val transitQueryEndpoints: Pair<LatLng, LatLng>? = null,
    val transitSource: String? = null,
    val transitFallback: Boolean = false,
    val transitPageError: String? = null,
    val transitPaging: Boolean = false,
    val engineOverride: RouteEngine? = null,
    val avoidTollsOverride: Boolean? = null,
    val avoidHighwaysOverride: Boolean? = null,
    val missingVignettes: List<VignetteCountry> = emptyList(),
) {
    fun orderedPlaces(): List<Place?> =
        if (reversed) listOf(destination) + stops.asReversed() + listOf(null)
        else listOf(start) + stops + destination

    fun replacingDestination(place: Place): DirectionsState =
        copy(destination = place, start = if (reversed) destination else start,
            stops = if (reversed) stops.asReversed() else stops, reversed = false,
            original = null, endNote = null, walkingEntrance = null, drivingEntrance = null, useRawDestination = false,
            smartEntranceEnabled = false, smartEntranceSearching = false, smartEntranceNotFound = false,
            startRequested = false, readyToStartRouteId = null)

    val missingOrigin: Boolean get() = start == null && !useCurrentOrigin && !reversed

    fun endpoints(current: LatLng?): Pair<LatLng?, LatLng?> =
        if (reversed) destination.location to current
        else (start?.location ?: current.takeIf { useCurrentOrigin }) to destination.location

    internal fun roadStart(here: LatLng?): RoadStart? {
        if (transit || missingOrigin) return null
        if (here == null) return RoadStart.WaitForLocation
        val chosen = route ?: return RoadStart.FindRoute
        if (!reversed && start == null) {
            val plannedFrom = routeOrigins[mode] ?: chosen.polyline.first()
            return if (here.distanceTo(plannedFrom) <= 95 || startRequested && readyToStartRouteId == chosen.id)
                RoadStart.Follow(chosen) else RoadStart.FindRoute
        }
        val points = orderedPlaces()
        val distanceToStart = points.first()?.location?.distanceTo(here) ?: 0.0
        if (!reversed && distanceToStart <= 70) {
            return RoadStart.Follow(chosen)
        }
        val destination = points.last() ?: Place("waypoint:${here.lat},${here.lng}", "Your location", here, "pin")
        val prefix = points.first()?.takeIf { it.location.distanceTo(here) > 70 }
        return RoadStart.ConnectToPlan(destination, listOfNotNull(prefix) + points.drop(1).dropLast(1).filterNotNull())
    }

    internal fun withRoadResult(
        mode: TravelMode, found: List<Route>, origin: LatLng, error: String, shouldStart: Boolean, isLiveStart: Boolean,
    ): DirectionsState {
        val failedStart = shouldStart && found.isEmpty()
        val nextRoutes = when {
            failedStart -> routes - mode
            found.isEmpty() -> routes
            else -> routes + (mode to found)
        }
        return copy(loading = loading - mode, routes = nextRoutes,
            routeOrigins = when {
                failedStart -> routeOrigins - mode
                found.isEmpty() -> routeOrigins
                else -> routeOrigins + (mode to origin)
            },
            errors = if (found.isEmpty()) errors + (mode to error) else errors - mode,
            selected = if (isLiveStart) 0 else selected,
            readyToStartRouteId = if (isLiveStart) found.firstOrNull()?.id else readyToStartRouteId,
            startRequested = startRequested && !failedStart)
    }

    val current: List<Route> get() = if (transit) emptyList() else routes[mode] ?: emptyList()
    val route: Route? get() = current.getOrNull(selected) ?: current.firstOrNull()
    val pickedTrip: TransitTrip? get() = if (transit) trips?.let { it.getOrNull(trip) ?: it.firstOrNull() } else null
}

/** A road tapped on the planned route, waiting for "Avoid" or "Cancel". */
data class AvoidAsk(val point: LatLng, val road: String?)

/** The whole app's state; the map and every sheet read it. */
class AppModel {
    val settings = AppSettings
    val location = LocationService
    val scope = MainScope()

    var query by mutableStateOf("")
    var searchPrompt by mutableIntStateOf(0)
        private set
    fun requestSearchPrompt() {
        searchPrompt++
    }

    /** Autocomplete while typing: Google's, or OpenStreetMap's without Google. */
    fun consumeSearchPrompt(): Boolean {
        if (searchPrompt == 0) return false
        searchPrompt = 0
        return true
    }

    // Display history only in autocomplete. Passing it to forMap biases city searches toward saved addresses.
    private var providerSuggestions = emptyList<Place>()
    var suggestions by mutableStateOf(SuggestParser.Result())
    private var suggestTask: Job? = null
    private var suggestedQuery: String? = null
    var results by mutableStateOf<List<Place>>(emptyList())
    var resultsTitle by mutableStateOf("")
    var canSearchHere by mutableStateOf(false)
        private set
    private var submittedSearch: Pair<String, String?>? = null
    private var searchCenter: LatLng? = null
    private var searchZoom: Double? = null

    fun noteSearchArea(center: LatLng, zoom: Double) {
        val previous = searchCenter ?: return
        val changedZoom = searchZoom?.let { abs(it - zoom) >= 1.0 } == true
        canSearchHere = submittedSearch != null && (previous.distanceTo(center) >= 300 || changedZoom)
    }

    fun searchHere() {
        val (text, title) = submittedSearch ?: return
        search(text, title, fromMap = true)
    }
    var selected by mutableStateOf<Place?>(null)
    var searching by mutableStateOf(false)
    var notice by mutableStateOf<String?>(null)
    var detent by mutableStateOf(SheetDetent.HALF)
    var openNowOnly by mutableStateOf(false)
    var rating4Only by mutableStateOf(false)
    var priceFilter by mutableStateOf<Int?>(null)
    var enrichingPrices by mutableStateOf(false)
    var sort by mutableStateOf(SortMode.RELEVANCE)
    private var priceEnrichJob: Job? = null
    private var placePriceJob: Job? = null
    private val priceEnrichGate = kotlinx.coroutines.sync.Semaphore(4)
    var directions by mutableStateOf<DirectionsState?>(null)
    var nav by mutableStateOf<Navigator?>(null)
        private set
    var transitGuidance by mutableStateOf<TransitGuidance?>(null)
    var transitAlternatives by mutableStateOf<List<TransitTrip>?>(null)
    var transitAlternativesLoading by mutableStateOf(false)
    var transitAlternativesError by mutableStateOf<String?>(null)
    var transitSkipping by mutableStateOf(false)
    var aboardCandidates by mutableStateOf<List<TransitAboard.Candidate>?>(null)
    var aboardLoading by mutableStateOf(false)
    var aboardPlanning by mutableStateOf(false)
    var aboardError by mutableStateOf<String?>(null)
    private var aboardJob: Job? = null
    private var transitFasterJob: Job? = null
    var navAlternativePreview by mutableStateOf<Route?>(null)
        private set
    var navAlternatives by mutableStateOf<List<Route>?>(null)
    var navAlternativesLoading by mutableStateOf(false)
    var navAlternativesError by mutableStateOf<String?>(null)
    private var transitAltJob: Job? = null
    private var navAltJob: Job? = null
        private set
    val mapNavigator: Navigator? get() = nav ?: transitGuidance?.walking
    val isGuiding: Boolean get() = nav != null || transitGuidance != null
    private var transitWalkJob: Job? = null
    private var transitBoardJob: Job? = null
    private var transitClockJob: Job? = null
    private var transitDeparturesJob: Job? = null
    private var transitCameraAt = 0L
    var showLayers by mutableStateOf(false)
    var browseSearchOpen by mutableStateOf(false)
    var controlsEditorMode by mutableStateOf<MapControlMode?>(null)
    var settingsScreenName by mutableStateOf("MENU")
    var settingsTrail by mutableStateOf<List<String>>(emptyList())
    var settingsTarget by mutableStateOf<String?>(null)
    var placesMenuExpanded by mutableStateOf(false)
    var offlineSelecting by mutableStateOf(false)
    var offlineSettingsRequested by mutableStateOf(false)
    var preserveSettingsSubscreen by mutableStateOf(false)
    internal val settingsAccordions = mutableMapOf<String, app.kite.ui.M3AccordionController>()
    internal val savedAccordion = app.kite.ui.M3AccordionController(initialExpandAll = true, persist = true)
    internal val layersAccordion = app.kite.ui.M3AccordionController(initialExpandAll = true, persist = true)
    val settingsScroll = mutableMapOf<String, Int>()
    val savedScrollPositions = mutableMapOf<String, Pair<Int, Int>>()

    fun resetSettingsRoot() {
        settingsScreenName = "MENU"
        settingsTrail = emptyList()
        settingsTarget = null
        offlineSettingsRequested = false
        preserveSettingsSubscreen = false
    }
    var offlineMapShown by mutableStateOf(false)
    var offlineFocus by mutableStateOf<Pair<LatLng, Double>?>(null)
    var tab by mutableStateOf(AppTab.MAP)
    /** Live Waze reports in view, for the "Live from Waze" chip; null until Waze answers. */
    var wazeLiveCount by mutableStateOf<Int?>(null)
    /** The police risk around you (0 to 100), for the chip on the map. */
    var areaRisk by mutableStateOf<Int?>(null)
    /** A Waze report tapped on the map, shown in a small card. */
    var wazeInfo by mutableStateOf<WazeAlert?>(null)
    var surveillanceInfo by mutableStateOf<SurveillanceCamera?>(null)
    /** The live camera whose photo is open (tapped on the map or in a route's camera row). */
    var liveCam by mutableStateOf<LiveCam?>(null)
    /** The route's cameras in order, when the open one was picked from the route's row (for next/previous). */
    var liveCamRoute by mutableStateOf<List<LiveCam>>(emptyList())
    /** The "Add stop" search sheet. */
    var navigationPlace by mutableStateOf<Place?>(null)
        private set

    fun showNavigationPlace(place: Place?) {
        if (place != null) navOverview = false
        else navStopPreview = null
        if (nav?.arrived == false) navigationPlace = place
    }

    fun navigationPin(at: LatLng) = Place("pin:" + at.lat + "," + at.lng, "Dropped pin", at, "pin")

    fun addNavigationPlace(place: Place) {
        val n = nav?.takeUnless { it.arrived } ?: return
        if (n.stops.size >= 8 || n.stops.any(place::matchesNearby) || n.destination.matchesNearby(place)) return
        navigationPlace = null
        n.addStop(place)
        if (!n.following) recenterNav()
    }

    var addingStop by mutableStateOf(false)
    var placingStop by mutableStateOf(false)
        private set
    var measurement by mutableStateOf<Pair<LatLng, LatLng>?>(null)
    fun beginStopPin() {
        addingStop = false
        stopPinWasFollowing = stopSearch?.wasFollowing ?: (nav?.following == true)
        closeStopSearch(restore = false)
        nav?.following = false
        browseFollowing = false
        placingStop = true
    }

    private var stopPinWasFollowing = false
    fun finishStopPin(at: LatLng? = null, restorePicker: Boolean = at == null) {
        if (!placingStop) return
        placingStop = false
        if (at != null) acceptStop(StopCandidate(Place("pin:${at.lat},${at.lng}", "Dropped pin", at, "pin"), null, 0.0))
        if (stopPinWasFollowing && nav != null) recenterNav()
        else if (at == null && nav == null) frameRoute()
        stopPinWasFollowing = false
        if (at == null && restorePicker && (directions != null || nav != null)) addingStop = true
    }
    var stopSearch by mutableStateOf<StopSearch?>(null)
        private set
    private var stopSearchJob: Job? = null
    var picking by mutableStateOf<PickKind?>(null)
    var shortcutDraft by mutableStateOf<Place?>(null)
    var showSteps by mutableStateOf(false)
    /** A drive that was under way when the app last closed, offered again on the home map. */
    var resumeOffer by mutableStateOf<SavedTrip?>(null)
    private var tripSavedAt = 0L
    /** Bumped when the map should redraw overlays that don't come from a state value. */
    var mapTick by mutableIntStateOf(0)
    /** Bumped when async OSRM road/walk shaping updates a Google Transit trip's geometry. */
    var transitShapeVersion by mutableIntStateOf(0)
    private var transitShapeJob: Job? = null
    /** Which way the map faces, for the compass button. */
    var mapHeading by mutableStateOf(0.0)
    /**
     * The browse map's 3D, 2D or north-up button. North up is the map as it always was; 3D and 2D
     * follow you round like the driving map, without a route. Starts north up each time Kite opens.
     */
    var browseLook by mutableStateOf(settings.defaultBrowseLook)
    /** Whether the browse map is following you in 3D or 2D; dragging the map stops it. */
    var browseFollowing by mutableStateOf(false)
    val allowsAmbientPlaces: Boolean by androidx.compose.runtime.derivedStateOf {
        val city = selected ?: results.firstOrNull()
        !searching && (results.isEmpty() || (city != null && CityBoundaryLookup.isGeographicCandidate(city)))
    }
    /** Effective map POI suppression derived from active Street View / Transit layer preferences. */
    var muteTransitAlerts by mutableStateOf(false)
    var muteStreetAlerts by mutableStateOf(false)
    val alertsMuted: Boolean get() = !isGuiding && (
        muteTransitAlerts && (settings.transitLines || settings.liveTransitVehicles) ||
        muteStreetAlerts && (settings.streetViewCoverage || streetView != null))
    val hideMapPois: Boolean
        get() {
            val svActive = (settings.streetViewCoverage || streetView != null) && !settings.noGoogle
            val transitActive = (settings.transitLines || settings.liveTransitVehicles) && !isGuiding
            return transitDetail != null || mapTransitTrip != null || (svActive && settings.streetViewHideIcons) || (transitActive && settings.transitHideIcons)
        }

    fun toggleActiveLayerHideIcons() {
        val svActive = (settings.streetViewCoverage || streetView != null) && !settings.noGoogle
        val transitActive = (settings.transitLines || settings.liveTransitVehicles) && !isGuiding
        val next = !hideMapPois
        if (svActive) settings.streetViewHideIcons = next
        if (transitActive) settings.transitHideIcons = next
    }
    /** Street View opened from a place. */
    var streetView by mutableStateOf<StreetViewRequest?>(null)
        private set
    var streetViewMapExpanded by mutableStateOf(false)
    var streetViewFrame by mutableStateOf<StreetViewFrame?>(null)
        private set
    var streetViewTap by mutableStateOf<Pair<LatLng, Long>?>(null)
        private set
    /** Place card opened from a POI tap on the Street View split map (keeps Street View open underneath). */
    var streetViewPlace by mutableStateOf<Place?>(null)
        private set
    private var streetViewPlaceJob: Job? = null
    private var beforeStreetView: CameraPosition? = null
    private var streetViewTapNumber = 0L

    data class FlyoverState(
        val title: String,
        val center: LatLng,
        val zoom: Double,
        val pitch: Double = 62.0,
        val paused: Boolean = false,
        val speed: Float = 1.0f,
        val startBearing: Double = 0.0,
    )
    var flyover by mutableStateOf<FlyoverState?>(null)
    private var beforeFlyover: CameraPosition? = null

    fun startFlyover(place: Place) {
        val current = visibleCamera?.invoke() ?: map?.cameraPosition
        beforeFlyover = current
        browseFollowing = false
        val zoom = if (CityBoundaryLookup.isGeographicCandidate(place)) 15.8 else 16.8
        flyover = FlyoverState(
            title = place.name,
            center = place.location,
            zoom = zoom,
            pitch = 62.0,
            startBearing = current?.bearing ?: 0.0,
        )
    }

    fun stopFlyover() {
        flyover = null
        val prev = beforeFlyover
        beforeFlyover = null
        if (prev != null) map?.let { MapCam.animate(it, prev, ms = 420, native = nativeCamera, keepPadding = true) }
    }

    fun openStreetView(request: StreetViewRequest) {
        if (streetView == null) beforeStreetView = visibleCamera?.invoke() ?: map?.cameraPosition
        browseFollowing = false
        streetViewPlace = null
        streetView = request
    }

    fun openStreetViewPlace(place: Place) {
        streetViewPlaceJob?.cancel()
        val withDist = place.copy(distanceMeters = userLatLng?.distanceTo(place.location))
        streetViewPlace = withDist
        if (settings.noGoogle || (withDist.featureId != null && withDist.rating != null && !withDist.address.isNullOrBlank())) return
        streetViewPlaceJob = scope.launch {
            val found = runCatching {
                GoogleClient.shared.search(withDist.name, withDist.location, 400.0, pages = 1)
            }.getOrDefault(emptyList())
            val best = found.filter { it.location.distanceTo(withDist.location) < 160 && similarNames(it.name, withDist.name) }
                .minByOrNull { it.location.distanceTo(withDist.location) } ?: return@launch
            if (streetViewPlace?.id == withDist.id) {
                streetViewPlace = best.copy(distanceMeters = userLatLng?.distanceTo(best.location))
            }
        }
    }

    fun closeStreetViewPlace() {
        streetViewPlaceJob?.cancel()
        streetViewPlace = null
    }

    fun closeStreetView() {
        streetViewPlaceJob?.cancel()
        streetViewPlace = null
        streetView = null
        streetViewFrame = null
        streetViewTap = null
        streetViewMapExpanded = false
        mapTick++
        val camera = beforeStreetView
        beforeStreetView = null
        scope.launch {
            // Let the shared map regain its full viewport before smoothly restoring camera & POI layers.
            delay(85)
            if (streetView == null) {
                if (camera != null) map?.let { MapCam.animate(it, camera, ms = 240, native = nativeCamera, keepPadding = true) }
                mapTick++
            }
        }
    }

    private var streetViewLookupJob: Job? = null

    fun streetViewMapTapped(point: LatLng): Boolean {
        if (streetView != null) {
            streetViewTap = point to ++streetViewTapNumber
            return true
        }
        if (settings.streetViewCoverage && !settings.noGoogle && nav == null && directions == null &&
            transitGuidance == null && measurement == null) {
            openStreetViewAt(point)
            return true
        }
        return false
    }

    private suspend fun findNearestStreetView(point: LatLng): StreetView.Panorama? = withContext(Dispatchers.IO) {
        for (radius in intArrayOf(95, 220, 450)) {
            val hit = runCatching { StreetView.find(point, radius) }.getOrNull()
            if (hit != null) return@withContext hit
        }
        null
    }

    fun openStreetViewAt(point: LatLng, label: String? = null) {
        streetViewLookupJob?.cancel()
        notice = kt("Opening Street View…", "Otevírám Street View…")
        streetViewLookupJob = scope.launch {
            val pano = findNearestStreetView(point)
            if (pano != null) {
                notice = null
                val look = if (pano.location.distanceTo(point) > 3.0) Geo.bearing(pano.location, point) else pano.heading
                openStreetView(StreetViewRequest(label ?: kt("Street View", "Street View"), pano, look))
            } else {
                notice = kt("No Street View near this spot.", "V tomto místě není Street View.")
            }
        }
    }

    fun updateStreetViewFrame(pano: StreetView.Panorama, heading: Double) {
        if (streetView == null) return
        streetViewFrame = StreetViewFrame(pano.location, (heading / 2.0).roundToInt() * 2, pano.links.map { it.at })
    }

    fun centerStreetView(at: LatLng, keepZoom: Boolean = true) {
        if (streetView == null) return
        val m = map ?: return
        val current = visibleCamera?.invoke() ?: m.cameraPosition
        val zoom = if (keepZoom) current.zoom.coerceAtLeast(16.0) else 17.4
        MapCam.animate(m, CameraPosition.Builder().target(at.ml()).zoom(zoom).tilt(0.0).bearing(0.0).build(),
            ms = 200, native = nativeCamera)
    }
    /** The driving view with no route, switched to by itself when you set off (null when not driving). */
    var cruise by mutableStateOf<Cruise?>(null)
    /** When fast driving with no route began, for switching to the driving view after a few seconds. */
    private var movingSince: Long? = null
    /** Closed with the ✕: stays closed until the car next stops for a while. */
    private var cruiseClosed = false
    private var cruiseClosedStill: Long? = null

    var map: MapLibreMap? = null
        set(v) { field = v; glide.map = v }
    var nativeCamera: ((CameraPosition, Int) -> Boolean)? = null
    var visibleCamera: (() -> CameraPosition?)? = null
    var refreshedTransit by mutableStateOf<TransitTrip?>(null)
    fun latestTransit(trip: TransitTrip?): TransitTrip? = refreshedTransit?.takeIf { it.id == trip?.id } ?: trip
    var departurePreview by mutableStateOf<TransitTrip?>(null)
        private set
    val mapTransitTrip: TransitTrip?
        get() = if (transitDetail != null) null else transitGuidance?.trip ?: if (nav == null) directions?.pickedTrip ?: departurePreview else null
    var transitVehicleInfo by mutableStateOf<TransitVehicleInfo?>(null)
        private set
    var liveTransitVehicles by mutableStateOf<List<ObehyVehicle>>(emptyList())
    val transitFocused: Boolean get() = transitDetail != null || activeObehyLineShape.isNotEmpty() || mapTransitTrip != null
    var transitTapChoice by mutableStateOf<Pair<Place, ObehyVehicle>?>(null)
    var selectedLiveVehicle by mutableStateOf<ObehyVehicle?>(null)
    var activeObehyLineShape by mutableStateOf<List<List<LatLng>>>(emptyList())
    var activeObehyStops by mutableStateOf<List<Place>>(emptyList())
    var activeObehyColor by mutableStateOf<String?>(null)
    private var obehyVehicleRouteJob: Job? = null
    internal var obehyScreen by mutableStateOf<app.kite.ui.ObehyScreen?>(null)

    private var lineVehicle by mutableStateOf<ObehyVehicle?>(null)
    val focusedVehicle: ObehyVehicle? get() {
        val original = lineVehicle ?: selectedLiveVehicle ?: return null
        return liveTransitVehicles.firstOrNull { it.id == original.id && (original.tripId == null || it.tripId == original.tripId) }
            ?: original.takeIf { System.currentTimeMillis() - it.reportedAt < 5 * 60_000L }
    }

    fun clearActiveObehyLine() {
        lineVehicle = null
        obehyVehicleRouteJob?.cancel()
        obehyVehicleRouteJob = null
        activeObehyLineShape = emptyList()
        activeObehyStops = emptyList()
        activeObehyColor = null
    }

    fun showObehyRouteOnMap(
        paths: List<List<LatLng>>,
        stops: List<Place>,
        colorHex: String? = null,
        frameRoute: Boolean = true,
        vehicle: ObehyVehicle? = null,
        frameBottom: Float = 0.26f,
        frameTop: Int = 96,
    ) {
        lineVehicle = vehicle
        val effectivePaths = paths.ifEmpty {
            val stopPoints = stops.map { it.location }.filter { it.isWebMercatorCoordinate() }
            if (stopPoints.size >= 2) listOf(stopPoints) else emptyList()
        }
        if (effectivePaths.isEmpty()) return
        tab = AppTab.MAP
        activeObehyLineShape = effectivePaths
        activeObehyStops = stops
        activeObehyColor = colorHex
        if (frameRoute) {
            frame(
                effectivePaths.flatten(),
                bottomFraction = frameBottom,
                top = frameTop,
                flat = true,
                duration = if (AppSettings.reducedMotion) 0 else 480,
            )
        }
    }

    fun selectLiveTransitVehicle(id: String?): Boolean {
        val vehicle = liveTransitVehicles.firstOrNull { it.id == id } ?: focusedVehicle?.takeIf { it.id == id } ?: return false
        if (transitDetail == TransitDetail.Vehicle(vehicle.id)) return true
        boundaryJob?.cancel()
        highlightedArea = null
        rememberBeforeTransitDetail()
        closeTransitStop()
        closeTransitVehicle()
        clearActiveObehyLine()
        selectedLiveVehicle = vehicle
        openTransitDetail(TransitDetail.Vehicle(vehicle.id))
        loadLiveVehicleRouteOnMap(vehicle)
        return true
    }

    /** A stop of the route on the map: part of the open line or vehicle page, or a stop card. */
    fun tapRouteStop(stop: Place) {
        showTransitStop(stop, keepObehyLine = true)
    }

    private fun loadLiveVehicleRouteOnMap(vehicle: ObehyVehicle) {
        obehyVehicleRouteJob?.cancel()
        val fallbackColor = String.format("#%06X", TransitLeg(false, vehicle.mode).mapColor and 0xFFFFFF)
        obehyVehicleRouteJob = scope.launch {
            try {
                val motis = listOf(TransitProviderId.TRANSITOUS, TransitProviderId.OBEHY_MOTIS)
                    .firstOrNull { vehicle.source == it.wire + "-rt" || vehicle.source == it.wire + "-tt" }
                if (motis != null) {
                    val client = TransitRouter.motisFor(motis)
                    val id = vehicle.tripId ?: return@launch
                    val leg = optionalData("Transitous vehicle route") {
                        withContext(Dispatchers.IO) { client.fetchTripLeg(id) }
                    } ?: return@launch
                    ensureActive()
                    val stops = leg.calls.mapNotNull { call ->
                        TransitMapStop.forCall(call.stopId, call.name, call.at, leg.mode, motis)
                    }
                    showObehyRouteOnMap(listOf(leg.path).filter { it.size >= 2 }, stops, fallbackColor, frameRoute = false, vehicle = vehicle)
                    transitTripRun = TransitDetailParser.trip(leg, null, vehicle.id, vehicle.source)
                    val live = optionalData("Transit vehicle live") { withContext(Dispatchers.IO) { client.live(leg) } }
                    if (transitDetail != TransitDetail.Vehicle(vehicle.id)) return@launch
                    transitTripRun = app.kite.TransitDetailParser.trip(leg, live, vehicle.id, vehicle.source)
                    return@launch
                }
                val today = java.time.LocalDate.now(java.time.ZoneId.of("Europe/Prague")).toString()
                var tripId = vehicle.tripId
                var serviceDate = vehicle.serviceDate ?: today
                if (tripId == null) {
                    val detail = withContext(Dispatchers.IO) {
                        runCatching { ObehyApi.Passenger.vehicle(vehicle.id) }.getOrNull()
                    } ?: return@launch
                    val row = detail["vehicle"].asMap().orEmpty()
                    tripId = (row["trip_id"] as? String)?.takeIf(String::isNotBlank) ?: return@launch
                    serviceDate = (row["service_date"] as? String)?.takeIf(String::isNotBlank) ?: serviceDate
                }
                val tripData = withContext(Dispatchers.IO) {
                    runCatching { ObehyApi.Passenger.trip(tripId, serviceDate, "shape,run") }.getOrNull()
                } ?: return@launch
                val paths = ObehyApi.shape(tripData["shape"])
                val stops = obehyStopsFromRecords(tripData["calls"].asMaps().orEmpty())
                val line = tripData["line"].asMap().orEmpty()
                val lineColor = Transitous.hex(line["color"])?.let { String.format("#%06X", it and 0xFFFFFF) }
                    ?: (line["mode"] as? String)?.takeIf(String::isNotBlank)?.let {
                        String.format("#%06X", TransitLeg(false, it).mapColor and 0xFFFFFF)
                    } ?: fallbackColor
                val effectivePaths = paths.ifEmpty {
                    val pts = stops.map { it.location }.filter { it.isWebMercatorCoordinate() }
                    if (pts.size >= 2) listOf(pts) else emptyList()
                }
                if (effectivePaths.isNotEmpty()) {
                    activeObehyLineShape = effectivePaths
                    activeObehyStops = stops
                    activeObehyColor = lineColor
                    lineVehicle = vehicle
                }
                if (transitDetail != TransitDetail.Vehicle(vehicle.id)) return@launch
                transitTripRun = app.kite.TransitDetailParser.trip(tripData, vehicle, System.currentTimeMillis())
            } finally {
                if (isActive && transitDetail == TransitDetail.Vehicle(vehicle.id)) transitLoadFailed = transitTripRun == null
            }
        }
    }

    internal fun obehyStopsFromRecords(rows: List<ObehyRecord>): List<Place> = rows.mapIndexedNotNull { idx, row ->
        ObehyApi.stopPlace(row) ?: ObehyApi.coordinates(row)?.let { at ->
            val name = (row["name"] as? String)?.takeIf(String::isNotBlank) ?: return@mapIndexedNotNull null
            val rawId = (row["location_id"] as? String)?.takeIf(String::isNotBlank)
                ?: (row["stop_id"] as? String)?.takeIf(String::isNotBlank)
                ?: "obehy-stop:$idx:${at.lat},${at.lng}"
            val id = if (rawId.startsWith("transit:") || rawId.startsWith("transit-station:")) rawId else "transit:$rawId"
            Place(id, name, at, TransitProviderId.OBEHY_API.wire, category = "Transit stop")
        }
    }

    // ── The line page and the live-vehicle page: the route on the map, the stops on a timeline below ──

    internal sealed interface TransitDetail {
        data class Line(val routeId: String, val label: String) : TransitDetail
        data class Vehicle(val vehicleId: String) : TransitDetail
        data class Service(val departure: Transitous.Departure) : TransitDetail
    }

    // One entry per drill-down. CameraPosition includes the native pixel insets,
    // which must be restored verbatim for a tilted or off-centre view.
    private class TransitDetailSnapshot(
        val camera: CameraPosition?, val stop: Place?, val stopDetent: SheetDetent,
        val entry: SheetDetent, val underlying: SheetDetent?, val stopCamera: CameraPosition?,
        val detail: TransitDetail?, val height: SheetDetent, val direction: Int,
        val line: TransitLineInfo?, val timetable: ObehyRecord?, val run: TransitTripRun?,
        val shape: List<List<LatLng>>, val stops: List<Place>, val color: String?,
        val vehicle: ObehyVehicle?, val selected: Place?, val board: Transitous.Board?,
        val nearby: Boolean, val following: Boolean, val failed: Boolean,
    )
    private val transitParents = ArrayDeque<TransitDetailSnapshot>()
    var transitDepth by mutableIntStateOf(0)
        private set
    var transitLoadFailed by mutableStateOf(false)
        private set
    private var stopReturnCamera: CameraPosition? = null
    private var boardJob: Job? = null
    var boardFinished by mutableStateOf(false)
        private set

    private fun restoreTransitCamera(camera: CameraPosition?) {
        val m = map ?: return
        if (camera != null && !isGuiding) MapCam.animate(m, camera, keepPadding = true,
            ms = if (settings.reducedMotion) 0 else 255, native = nativeCamera)
    }

    private var transitDetailJob: Job? = null
    internal var transitDetail by mutableStateOf<TransitDetail?>(null)
        private set
    var transitDetailDetent by mutableStateOf(SheetDetent.PEEK)
    var transitDetailDirection by mutableIntStateOf(0)
        private set
    var selectedTransitStop by mutableStateOf<Place?>(null)
        private set
    /** Set when the stop was picked on the map, so the timeline scrolls to it. */
    var transitStopScrollRequest by mutableIntStateOf(0)
        private set
    internal var transitLineInfo by mutableStateOf<TransitLineInfo?>(null)
        private set
    internal var transitLineTimetable by mutableStateOf<ObehyRecord?>(null)
        private set
    internal var transitTripRun by mutableStateOf<TransitTripRun?>(null)
        private set
    var selectedStopBoard by mutableStateOf<Transitous.Board?>(null)
        private set

    private fun rememberBeforeTransitDetail() {
        transitParents.addLast(TransitDetailSnapshot(
            visibleCamera?.invoke() ?: map?.cameraPosition, transitStopInfo, transitStopDetent,
            transitStopEntryDetent, detentUnderTransitStop, stopReturnCamera,
            transitDetail, transitDetailDetent, transitDetailDirection, transitLineInfo,
            transitLineTimetable, transitTripRun, activeObehyLineShape, activeObehyStops,
            activeObehyColor, selectedLiveVehicle, selectedTransitStop, selectedStopBoard,
            nearbyDeparturesOpen, browseFollowing, transitLoadFailed,
        ))
        transitDepth = transitParents.size
        nearbyDeparturesOpen = false
        stopReturnCamera = null
        browseFollowing = false
        boardJob?.cancel()
        transitLoadFailed = false
    }

    private fun openTransitDetail(detail: TransitDetail) {
        transitDetailJob?.cancel()
        transitDetailDirection = 0
        selectedTransitStop = null
        selectedStopBoard = null
        transitLineInfo = null
        transitLineTimetable = null
        transitTripRun = null
        transitDetailDetent = if (transitParents.lastOrNull()?.let { it.stop != null && it.stopDetent == SheetDetent.FULL } == true)
            SheetDetent.FULL else SheetDetent.HALF
        tab = AppTab.MAP
        if (selected != null) closePlace(restoreViewport = false)
        transitDetail = detail
    }

    /** A line from one of its departures: the line's page where the feed has one, otherwise its next service. */
    fun openTransitLine(departure: Transitous.Departure) {
        val routeId = departure.routeId
        if (routeId != null) {
            openTransitLine(routeId, departure.line)
            return
        }
        previewDeparture(departure)
    }

    fun openTransitLine(routeId: String, label: String) {
        rememberBeforeTransitDetail()
        closeTransitStop()
        closeTransitVehicle()
        clearActiveObehyLine()
        selectedLiveVehicle = null
        openTransitDetail(TransitDetail.Line(routeId, label))
        transitDetailJob = scope.launch {
            val today = java.time.LocalDate.now(java.time.ZoneId.of("Europe/Prague")).toString()
            val record = optionalData("Obehy line") { ObehyApi.Passenger.line(routeId, today, "shape") }
            if (transitDetail != TransitDetail.Line(routeId, label)) return@launch
            transitLineInfo = record?.let(app.kite.TransitDetailParser::line)
                ?: TransitLineInfo(TransitLeg(false, "", label), routeId, null, null, emptyList(), emptyList(), emptyList(), null, null, today)
            applyTransitLineDirection(0, framed = true)
            val timetable = optionalData("Obehy line timetable") { ObehyApi.Passenger.lineTimetable(routeId, today) }
            if (transitDetail == TransitDetail.Line(routeId, label)) transitLineTimetable = timetable
        }
    }

    fun chooseTransitDetailDirection(index: Int) {
        if (transitDetailDirection == index) return
        applyTransitLineDirection(index, framed = true)
    }

    private fun applyTransitLineDirection(index: Int, framed: Boolean) {
        val info = transitLineInfo ?: return
        val pattern = info.patterns.getOrNull(index) ?: return
        transitDetailDirection = index
        selectedTransitStop = null
        selectedStopBoard = null
        val color = info.line.color?.let { String.format("#%06X", it and 0xFFFFFF) }
        // The page keeps the map above the timeline, so the route is framed in the upper half.
        showObehyRouteOnMap(pattern.paths, pattern.stops, color, frameRoute = framed, frameBottom = 0.52f, frameTop = 76)
        if (framed) browseFollowing = false
    }

    /** A stop picked on the map or in the timeline: highlighted in both, its departures shown under it. */
    fun selectTransitDetailStop(stop: Place?, fromMap: Boolean = false) {
        if (selectedTransitStop?.id == stop?.id) return
        selectedTransitStop = stop
        selectedStopBoard = null
        if (stop == null) return
        if (fromMap) {
            // Picked on the map: the timeline comes up and scrolls to the stop.
            transitStopScrollRequest++
            if (transitDetailDetent == SheetDetent.PEEK) transitDetailDetent = SheetDetent.HALF
        }
        // The departures of this line at this stop, live where the feed has them.
        val line = (transitTripRun?.line ?: transitLineInfo?.line)?.line
        boardFinished = false
        boardJob?.cancel()
        boardJob = scope.launch {
            val board = optionalData("Transit stop board") { TransitRouter.board(stop, settings.czechTransitSource, null, false, false) }
            ensureActive()
            if (selectedTransitStop?.id != stop.id) return@launch
            boardFinished = true
            selectedStopBoard = board?.let { b ->
                if (line.isNullOrBlank()) b else b.copy(departures = b.departures.filter { d -> app.kite.core.Place.fold(d.line) == app.kite.core.Place.fold(line) })
            }
        }
    }

    /** A stop tapped in the timeline: the map moves to it, animated, inside the area above the sheet. */
    fun focusTransitDetailStop(stop: Place) {
        selectTransitDetailStop(stop)
        if (mapNavigator?.following == true) return
        if (transitDetailDetent == SheetDetent.FULL) transitDetailDetent = SheetDetent.HALF
        val at = stop.location
        val zoom = (visibleCamera?.invoke()?.zoom ?: 16.0).coerceAtLeast(16.2)
        val m = map ?: return
        browseFollowing = false
        MapCam.animate(m, CameraPosition.Builder().target(at.ml()).zoom(min(zoom, 17.4)).tilt(0.0).build(),
            padding = intArrayOf(0, 76, 0, (mapHeightDp * 0.52f).toInt()), ms = if (AppSettings.reducedMotion) 0 else 380, native = nativeCamera)
    }

    /** Back from the page: to the map, the stop card and the selection exactly as they were before. */
    fun closeTransitDetail() {
        transitDetailJob?.cancel()
        boardJob?.cancel()
        clearActiveObehyLine()
        val back = transitParents.removeLastOrNull() ?: return
        transitDepth = transitParents.size
        transitDetail = back.detail
        transitLineInfo = back.line
        transitLineTimetable = back.timetable
        transitTripRun = back.run
        transitDetailDetent = back.height
        transitDetailDirection = back.direction
        selectedTransitStop = back.selected
        selectedStopBoard = back.board
        boardFinished = true
        activeObehyLineShape = back.shape
        activeObehyStops = back.stops
        activeObehyColor = back.color
        selectedLiveVehicle = back.vehicle
        transitStopInfo = back.stop
        transitStopDetent = back.stopDetent
        transitStopEntryDetent = back.entry
        detentUnderTransitStop = back.underlying
        stopReturnCamera = back.stopCamera
        nearbyDeparturesOpen = back.nearby
        browseFollowing = back.following
        transitLoadFailed = back.failed
        restoreTransitCamera(back.camera)
        mapTick++
    }

    fun backFromTransitDetail(): Boolean {
        if (transitDetail == null) return false
        closeTransitDetail()
        return true
    }

    private fun discardTransitHistory() {
        if (transitDetail == null) return
        stopReturnCamera = null
        transitDetailJob?.cancel()
        boardJob?.cancel()
        transitParents.clear()
        transitDepth = 0
        transitDetail = null
        transitLineInfo = null
        transitTripRun = null
        transitLineTimetable = null
        selectedLiveVehicle = null
        selectedTransitStop = null
        selectedStopBoard = null
        clearActiveObehyLine()
    }

    /** The vehicles drawn while a line or a vehicle is open: the one followed, or the line's own. */
    fun focusedTransitVehicles(): List<ObehyVehicle> {
        val detail = transitDetail
        if (detail is TransitDetail.Vehicle) return listOfNotNull(selectedLiveVehicle?.let { focusedVehicle ?: it })
        val label = transitLineInfo?.line?.line ?: (detail as? TransitDetail.Line)?.label ?: return emptyList()
        val key = app.kite.core.Place.fold(label)
        return liveTransitVehicles.filter { app.kite.core.Place.fold(it.line.orEmpty()) == key }
    }

    var transitStopDetent by mutableStateOf(SheetDetent.PEEK)
    var nearbyDeparturesOpen by mutableStateOf(false)
    var nearbyDeparturesAnchor by mutableStateOf<LatLng?>(null)

    fun openNearbyDepartures() {
        tab = AppTab.MAP
        closeTransitStop()
        nearbyDeparturesAnchor = userLatLng
        nearbyDeparturesOpen = true
    }

    var visibleStopPlatforms = emptyList<Place>()
    var transitStopInfo by mutableStateOf<Place?>(null)
        private set

    fun selectMapPlace(place: Place) {
        if (TransitMapStop.isStop(place)) showTransitStop(place) else select(place)
    }

    /** Height of the route card a stop card was opened over, so Back gives exactly that back. */
    private var detentUnderTransitStop: SheetDetent? = null
    /** The size the stop card was opened at; Back returns to it in one step and then closes. */
    private var transitStopEntryDetent: SheetDetent = SheetDetent.PEEK

    fun showTransitStop(place: Place, keepObehyLine: Boolean = false) {
        if (transitStopInfo?.id == place.id) return
        clearStationEntrance()
        entranceReturn = null
        boundaryJob?.cancel()
        highlightedArea = null
        if (transitStopInfo == null && (mapTransitTrip != null || transitDetail != null || keepObehyLine))
            stopReturnCamera = visibleCamera?.invoke() ?: map?.cameraPosition
        if (!keepObehyLine && transitDetail == null) clearActiveObehyLine()
        closeTransitVehicle()
        if (selected != null) closePlace(restoreViewport = false)
        nearbyDeparturesOpen = false
        val hasUnderlyingSheet = directions != null || isGuiding || transitDetail != null || departurePreview != null
        if (directions != null && detentUnderTransitStop == null) detentUnderTransitStop = detent
        val entry = if (hasUnderlyingSheet) SheetDetent.HALF else SheetDetent.PEEK
        if (transitStopInfo == null) transitStopEntryDetent = entry
        transitStopDetent = entry
        transitStopInfo = place
    }

    fun closeTransitStop() {
        clearStationEntrance()
        entranceReturn = null
        transitStopInfo = null
        restoreTransitCamera(stopReturnCamera)
        stopReturnCamera = null
        detentUnderTransitStop?.let { saved -> if (directions != null) detent = saved }
        detentUnderTransitStop = null
    }

    /** Back from a stop card: back to the size it opened at, and from there to what was before it. */
    fun backFromTransitStop(): Boolean {
        if (transitStopInfo == null) return false
        // An entrance of the stop was just shown on the map: back is the card as it stood, on the same tab.
        entranceReturn?.let { (size, camera) ->
            entranceReturn = null
            clearStationEntrance()
            transitStopDetent = size
            restoreTransitCamera(camera)
            return true
        }
        if (transitDetail != null || departurePreview != null || detentUnderTransitStop != null || transitStopDetent == transitStopEntryDetent || transitStopDetent == SheetDetent.PEEK) {
            closeTransitStop()
        } else {
            transitStopDetent = transitStopEntryDetent
        }
        return true
    }

    fun clearStationEntrance() {
        stationEntranceJob?.cancel()
        stationEntrance = null
    }


    fun showTransitVehicle(tripId: String, vehicle: String?, line: String?, estimated: Boolean): Boolean {
        if (tripId != mapTransitTrip?.id) return false
        val kind = TransitLeg.Vehicle.entries.firstOrNull { it.name == vehicle }
        transitVehicleInfo = kind?.let {
            closeTransitStop()
            TransitVehicleInfo(tripId, it, line.orEmpty(), estimated)
        }
        return kind != null
    }

    fun closeTransitVehicle() { transitVehicleInfo = null }
    var departureEstimate by mutableStateOf<LatLng?>(null)
    private var departureRequest: Job? = null
    private var departurePlace: Place? = null
    private var departureReturnsToMapStop = false

    private fun openService(departure: Transitous.Departure) {
        rememberBeforeTransitDetail()
        closeTransitStop()
        closeTransitVehicle()
        clearActiveObehyLine()
        selectedLiveVehicle = null
        val detail = TransitDetail.Service(departure)
        openTransitDetail(detail)
        transitDetailJob = scope.launch {
            val id = departure.obehyTripId
            val date = departure.serviceDate
            val run = optionalData("Service timeline") {
                withContext(Dispatchers.IO) {
                    if (id != null && date != null) {
                        val record = ObehyApi.Passenger.trip(id, date, "shape,run")
                        TransitDetailParser.trip(record, null, System.currentTimeMillis())
                    } else {
                        val client = TransitRouter.motisFor(departure.provider)
                        departure.tripId?.let { client.fetchTripLeg(it) }?.let {
                            TransitDetailParser.trip(it, null, null, null)
                        }
                    }
                }
            }
            ensureActive()
            if (transitDetail !== detail) return@launch
            transitTripRun = run
            transitLoadFailed = run == null
            if (run != null) showObehyRouteOnMap(run.paths.filter { it.size > 1 },
                run.stops.map { it.place }, String.format("#%06X", run.line.mapColor and 0xFFFFFF),
                frameRoute = transitStopInfo == null, frameBottom = 0.54f, frameTop = 76)
        }
    }

    fun previewDeparture(departure: Transitous.Departure, returnTo: Place? = null) {
        if (isGuiding) return
        if (transitStopInfo != null || transitDetail != null || departure.obehyTripId != null || nearbyDeparturesOpen) {
            openService(departure)
            return
        }
        val returnToMapStop = returnTo != null && transitStopInfo?.id == returnTo.id
        closeDeparturePreview(restorePlace = false)
        departureRequest = scope.launch {
            val trip = optionalData("Transit") { TransitRouter.motisFor(departure.provider).selectedDeparture(departure) }
            ensureActive()
            if (isGuiding) return@launch
            if (trip == null) {
                notice = "This service has no route geometry available."
                return@launch
            }
            clearSearch()
            closeDirections()
            departurePlace = returnTo
            departureReturnsToMapStop = returnToMapStop
            departurePreview = trip
            tab = AppTab.MAP
            frameTransitPath(trip.path, bottomFraction = 0.33f, top = 100)
            mapTick++
        }
    }

    fun closeDeparturePreview(restorePlace: Boolean = true) {
        departureRequest?.cancel()
        departureRequest = null
        departurePreview = null
        departureEstimate = null
        val place = departurePlace
        val returnToMapStop = departureReturnsToMapStop
        departurePlace = null
        departureReturnsToMapStop = false
        if (restorePlace && place != null) {
            if (returnToMapStop) showTransitStop(place) else select(place)
        }
        mapTick++
    }

    var transitLive by mutableStateOf<Map<String, TransitLive>>(emptyMap())
    /** The map view's size in dp, for framing. */
    var mapWidthDp = 400f
    var mapHeightDp = 800f
    /** Moves the nav arrow and camera every frame between GPS fixes. */
    val glide = NavGlide()
    private var routePlanJob: Job? = null
    private var preparedRoadControls: Pair<String, Deferred<Overpass.RouteControlsAndLanes?>>? = null
    var previewControls by mutableStateOf<List<Overpass.RoadControl>>(emptyList())
        private set
    var previewCameras by mutableStateOf<List<RoadCamera>>(emptyList())
        private set
    private var previewCameraJob: Job? = null

    private data class TrafficQuote(val seconds: Double?, val spans: List<TrafficSpan>)
    private val routerQuotes = mutableMapOf<String, TrafficQuote>()
    private var previewProvider = TrafficProvider.DEFAULT

    // The effect is scoped to the visible route. Keep the original quote even when
    // switching alternatives so repeated refreshes and provider switches are reversible.
    internal suspend fun previewTraffic(selected: Route?, provider: TrafficProvider) {
        val routes = directions?.routes?.get(TravelMode.DRIVE).orEmpty()
        routerQuotes.keys.retainAll(routes.map { it.id }.toSet())
        if (routes.isEmpty()) return
        val originals = routes.map { route ->
            val quote = routerQuotes.getOrPut(route.id) { TrafficQuote(route.trafficSeconds, route.trafficSpans) }
            route.copy(trafficSeconds = quote.seconds, trafficSpans = quote.spans)
        }
        fun publish(updated: List<Route>) {
            val current = directions?.routes?.get(TravelMode.DRIVE) ?: return
            if (current.map { it.id } != routes.map { it.id }) return
            val painted = current.zip(updated) { r, fresh ->
                r.copy(trafficSpans = fresh.trafficSpans, trafficSeconds = fresh.trafficSeconds)
            }
            if (painted != current) edit { it.copy(routes = it.routes + (TravelMode.DRIVE to painted)) }
        }
        if (provider != previewProvider || !settings.traffic && !settings.mapTraffic) publish(originals)
        if (!settings.traffic && !settings.mapTraffic) return
        previewProvider = provider
        if (selected?.mode != TravelMode.DRIVE || selected.polyline.size < 2) return
        // Do not substitute current conditions for a scheduled trip.
        if (directions?.roadTimeMillis != null) { publish(originals); return }
        val token = settings.activeMapboxToken
        val wazeAllowed = settings.wazeOn
        val googleAllowed = !settings.noGoogle
        val road = originals.firstOrNull { it.id == selected.id } ?: return
        var firstLookup = true
        while (currentCoroutineContext().isActive) {
            val fresh = try {
                withContext(Dispatchers.IO) {
                    when (provider) {
                        TrafficProvider.WAZE_JAMS -> Waze.jamsAlongRoute(selected.polyline)
                        TrafficProvider.DATEX_II -> DatexTraffic.alongRoute(selected.polyline)
                        TrafficProvider.DEFAULT -> {
                            val line = road.polyline
                            val cum = Geo.cumulative(line)
                            val length = cum.last()
                            if (length < 100.0) return@withContext emptyList<LiveTrafficSegment>()
                            val count = ceil(length / 1750.0).toInt().coerceIn(1, 21)
                            val via = (1 until count).map { Geo.point(line, length * it / count, cum) }
                            // Bind the lookup to the chosen geometry. Never switch the user's engine.
                            if (!Connectivity.online) return@withContext null
                            val measured = optionalData("Route traffic") {
                                when {
                                    firstLookup && road.source == "mapbox" && road.trafficSpans.isNotEmpty() -> road
                                    token != null -> MapboxDirections.routes(line.first(), line.last(), via,
                                        null, false, false, false, token).firstOrNull()
                                    googleAllowed && road.source != "google" ->
                                        Directions.routes(line.first(), line.last(), TravelMode.DRIVE,
                                            via = via.takeIf { it.size <= 8 } ?: (1..8).map { Geo.point(line, length * it / 9, cum) },
                                            engine = RouteEngine.GOOGLE).routes.firstOrNull()
                                    else -> null
                                }
                            }
                            val spans = measured?.takeUnless { it === road }?.let(LiveTraffic::roadMeasurements).orEmpty()
                            val extra = if (wazeAllowed) Waze.jamsAlongRoute(line) else null
                            if (measured == null && extra == null) null else spans + extra.orEmpty()
                        }
                    }
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (fresh != null) {
                val updated = withContext(Dispatchers.Default) { originals.map { LiveTraffic.preview(it, fresh) } }
                if (directions?.route?.id != selected.id || nav != null) return
                publish(updated)
            }
            firstLookup = false
            delay(if (provider == TrafficProvider.DEFAULT) 110_000L else 60_000L)
        }
    }

    fun dismissMapReport(): Boolean {
        if (stationEntrance != null && transitStopInfo != null) return true
        if (notice != null && nav == null) { notice = null; return true }
        if (wazeInfo != null) { wazeInfo = null; return true }
        val n = nav ?: return false
        if (n.wazeAhead == null) return false
        n.dismissWaze()
        return true
    }

    fun focusAhead(along: Double) {
        val n = nav ?: return
        val route = n.route
        if (route.polyline.size < 2) return
        val cumulative = Geo.cumulative(route.polyline)
        val target = Geo.point(route.polyline, along.coerceIn(0.0, cumulative.last()), cumulative)
        n.following = false
        frame(listOf(target), bottomFraction = 0.26f, top = 170, flat = true,
            duration = if (settings.reducedMotion) 0 else 420, singlePointZoom = 17.4)
    }

    fun prepareRoadControls(route: Route?) {
        val old = preparedRoadControls
        if (route == null || route.id != old?.first) {
            previewCameraJob?.cancel()
            previewControls = emptyList()
            previewCameras = emptyList()
        }
        if (route?.id == old?.first) return
        old?.second?.cancel()
        preparedRoadControls = null
        if (route == null || route.mode == TravelMode.BIKE) return
        preparedRoadControls = route.id to scope.async(Dispatchers.Default) {
            val walking = route.mode == TravelMode.WALK
            val fetchMeters = if (walking) 850.0 else settings.effectiveDrivingAheadFetchMeters()
            optionalData("Preview controls") {
                Overpass.controlsAndLanesOnRoute(Geo.slice(route.polyline, 0.0, fetchMeters), walking)
            }
        }
        val preparation = preparedRoadControls!!.second
        scope.launch {
            val result = preparation.await()
            if (directions?.route?.id == route.id) previewControls = result?.controls.orEmpty()
        }
        if (route.mode == TravelMode.DRIVE && (settings.speedCameras || settings.plateCameras)) {
            previewCameraJob = scope.launch {
                val line = withContext(Dispatchers.Default) { Geo.slice(route.polyline, 0.0, 6000.0) }
                WazeCameras.enabled = settings.wazeOn
                val result = optionalData("Preview cameras") {
                    Overpass.alongRoute(line, settings.speedCameras, settings.plateCameras, limits = false)
                } ?: return@launch
                if (directions?.route?.id == route.id) previewCameras = result.cameras
            }
        }
    }
    private var transitPlanJob: Job? = null
    var plannedStep by mutableStateOf<Maneuver?>(null)
        private set
    var transitStepPreview by mutableStateOf<TransitStepPreview?>(null)
        private set
    var navigatingStep by mutableStateOf<Maneuver?>(null)
        private set
    var highlightedArea by mutableStateOf<CityBoundary?>(null)
        private set
    private var boundaryJob: Job? = null
    private var transitLoadedAt = 0L
    private var searchTask: Job? = null

    init {
        location.onUpdate = { locationChanged(it) }
        // A drive cut short (the app closed, the phone restarted): offer it again, for two hours.
        settings.trip?.let { t ->
            if (!DemoScript.active && System.currentTimeMillis() - t.atMillis < 2 * 3600_000L) resumeOffer = t else settings.trip = null
        }
    }

    /** "Carry on": the same place, stops and way of travelling, started as soon as the route arrives. */
    fun resumeTrip() {
        val t = resumeOffer ?: return
        if (isGuiding) return
        resetPlanRequests()
        location.last?.let(::centerForNavigationStart)
        resumeOffer = null
        settings.trip = null
        selected = null
        results = emptyList()
        directions = DirectionsState(destination = t.destination, mode = TravelMode.entries.firstOrNull { it.raw == t.mode } ?: TravelMode.DRIVE,
            stops = t.stops, startRequested = true, smartEntranceEnabled = settings.autoSmartEntrance)
        detent = SheetDetent.HALF
        loadPlan()
    }

    fun dismissResume() {
        resumeOffer = null
        settings.trip = null
    }

    private fun rememberTrip(n: Navigator) {
        tripSavedAt = System.currentTimeMillis()
        settings.trip = SavedTrip(n.destination, n.stops, n.route.mode.raw, tripSavedAt)
    }

    fun edit(f: (DirectionsState) -> DirectionsState) { directions?.let { directions = f(it) } }

    val userLatLng: LatLng? get() = location.last?.coord

    // Search

    val visibleResults: List<Place> by androidx.compose.runtime.derivedStateOf {
        var r = results
        if (openNowOnly) r = r.filter { it.openNow == true }
        if (rating4Only) r = r.filter { (it.rating ?: 0.0) >= 4 }
        priceFilter?.let { lvl -> r = r.filter { it.priceLevel == lvl } }
        val distAnchor = userLatLng ?: searchCenter
        when (sort) {
            SortMode.RELEVANCE -> r
            SortMode.DISTANCE -> r.sortedBy { it.distanceMeters ?: distAnchor?.distanceTo(it.location) ?: Double.MAX_VALUE }
            SortMode.RATING -> r.sortedWith(
                compareByDescending<Place> { it.rating ?: -1.0 }
                    .thenByDescending { it.reviewCount ?: 0 },
            )
            SortMode.PRICE_LOW -> r.sortedWith(
                compareBy<Place> { it.priceSortValue == null }
                    .thenBy { it.priceSortValue ?: Double.MAX_VALUE }
                    .thenBy { it.priceLevel ?: Int.MAX_VALUE },
            )
            SortMode.PRICE_HIGH -> r.sortedWith(
                compareBy<Place> { it.priceSortValue == null }
                    .thenByDescending { it.priceSortValue ?: -Double.MAX_VALUE }
                    .thenByDescending { it.priceLevel ?: Int.MIN_VALUE },
            )
        }
    }

    val viewport: Pair<LatLng, Double?> get() = searchViewport()
    internal fun searchViewport(fromMap: Boolean = false): Pair<LatLng, Double?> {
        val initial = LocationService.mapStartPosition() ?: settings.home?.location ?: LatLng(0.0, 0.0)
        val liveCam = visibleCamera?.invoke()
        val m = map
        val cam = liveCam ?: m?.cameraPosition ?: return Pair(initial, null)
        val c = cam.target ?: return Pair(initial, null)
        val center = c.kite()
        val span = if (liveCam != null || m == null) {
            val metersPerTile = 40_075_016.686 * kotlin.math.cos(Math.toRadians(center.lat)).coerceAtLeast(0.1) /
                Math.pow(2.0, cam.zoom.coerceIn(1.0, 21.0))
            metersPerTile * (mapWidthDp.coerceAtLeast(320f) / 256.0) / 1.4
        } else {
            val b = m.projection.visibleRegion.latLngBounds
            LatLng(b.latitudeSouth, b.longitudeWest).distanceTo(LatLng(b.latitudeNorth, b.longitudeEast)) / 1.4
        }
        // A world view provides little local context for addresses or nearby businesses.
        val here = LocationService.mapStartPosition()
        if (!fromMap && here != null && span > 120_000) return Pair(here, 20_000.0)
        return Pair(center, span.takeIf { it.isFinite() && it > 0 }?.coerceIn(1_500.0, 120_000.0))
    }

    private var searchGeneration = 0

    fun search(text: String? = null, title: String? = null, fromMap: Boolean = false, osmArea: Pair<LatLng, Double?>? = null) {
        val raw = (text ?: query).trim()
        if (raw.isEmpty()) return
        val smart = if (title == null && osmArea == null && !MapLinks.looksLikeLink(raw))
            SmartMapQuery.parse(raw) else SmartMapQuery(raw)
        val q = smart.term
        val gen = ++searchGeneration
        discardTransitHistory()
        closeTransitStop()
        if (title == null && MapLinks.looksLikeLink(q)) { openLink(q); return }
        query = title ?: raw
        settings.addRecent(title ?: raw)
        searchTask?.cancel()
        priceEnrichJob?.cancel()
        enrichingPrices = false
        resetPlanRequests()
        selected = null
        directions = null
        searching = true
        notice = null
        if (!fromMap) {
            openNowOnly = smart.open
            rating4Only = smart.rated
            priceFilter = null
            sort = when {
                smart.nearest -> SortMode.DISTANCE
                smart.cheap -> SortMode.PRICE_LOW
                smart.rated -> SortMode.RATING
                else -> SortMode.RELEVANCE
            }
        }
        val view = osmArea ?: searchViewport(fromMap)
        val vp = if (!fromMap && smart.nearest && smart.town == null)
            (userLatLng ?: view.first) to view.second else view
        submittedSearch = raw to title
        searchCenter = vp.first
        searchZoom = visibleCamera?.invoke()?.zoom ?: map?.cameraPosition?.zoom
        canSearchHere = false
        val searchSource = if (settings.noGoogle) SearchSource.OSM else settings.searchSource
        val osmOnly = searchSource == SearchSource.OSM || osmArea != null
        val facility = if (osmOnly) OutdoorData.kind(q) else null
        if (facility != null) {
            results = emptyList()
            resultsTitle = title ?: q
        }
        val useBoth = searchSource == SearchSource.BOTH
        val user = userLatLng
        val personalMatches = if (!fromMap && title == null) settings.personalSearchMatches(q, user, limit = 5) else emptyList()
        val sameQuery = !fromMap && smart.town == null && suggestedQuery == Place.fold(q)
        val pendingSuggestions = suggestTask.takeIf { sameQuery }
        val visibleSuggestions = providerSuggestions.takeIf { sameQuery }.orEmpty()
        val openPreview = if (osmOnly && facility == null) PlaceSearch.forMap(q, vp.first, vp.second, emptyList(), visibleSuggestions) else emptyList()
        if (openPreview.isNotEmpty()) {
            resultsTitle = title ?: q
            results = openPreview
            detent = SheetDetent.HALF
        }
        searchTask = scope.launch {
            val town = smart.town?.takeUnless { fromMap }
            val city = if (town != null && Connectivity.online) optionalData("Town") {
                withTimeoutOrNull(2500) {
                    Photon.search(town, vp.first, 6).firstOrNull {
                        Place.fold(it.name) == Place.fold(town) && CityBoundaryLookup.isGeographicCandidate(it)
                    }
                }
            } else null
            ensureActive()
            val vp = if (city != null) city.location to 15_000.0 else vp
            val q = if (town != null && city == null) "$q $town" else q
            searchCenter = vp.first
            suspend fun localSearch() = withContext(Dispatchers.IO) {
                val center = if (city != null || facility != null || fromMap) vp.first else user ?: vp.first
                val hits = OfflineStore.searchLocal(KiteApp.app, q, center)
                if (facility == null) hits else hits.filter {
                    it.category?.let(OutdoorData::kind) == facility &&
                        it.location.distanceTo(center) <= ((vp.second ?: 4000.0) / 2).coerceIn(1200.0, 6000.0)
                }
            }
            var offlineUsed = false
            val answer = if (!Connectivity.online) {
                offlineUsed = true
                val localHits = localSearch()
                PlaceSearch.Result(localHits)
            } else if (osmOnly) {
                PlaceSearch.Result(OpenPlaceSearch.search(q, vp.first, vp.second).ifEmpty { openPreview })
            } else coroutineScope {
                val full = async { PlaceSearch.search(q, vp.first, vp.second, useGoogle = true) }
                val osmParallel = if (useBoth) async {
                    runCatching { OpenPlaceSearch.search(q, vp.first, vp.second) }.getOrDefault(emptyList())
                } else null
                val local = async {
                    if (OutdoorData.classicKind(q) != null) return@async emptyList()
                    if (visibleSuggestions.isNotEmpty()) return@async visibleSuggestions
                    if (pendingSuggestions?.isActive == true) {
                        pendingSuggestions.join()
                        if (suggestedQuery == Place.fold(q) && providerSuggestions.isNotEmpty()) return@async providerSuggestions
                    }
                    try {
                        GoogleClient.shared.suggest(q, vp.first, vp.second ?: 20_000.0).places
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
                val r = full.await()
                val osmHits = osmParallel?.await().orEmpty()
                val basePlaces = if (osmHits.isEmpty()) r.places else OutdoorData.combine(r.places, osmHits)
                val found = PlaceSearch.forMap(q, vp.first, vp.second, basePlaces, local.await())
                val places = if (found.isNotEmpty() || OutdoorData.classicKind(q) != null) found
                    else PlaceSearch.forMap(q, vp.first, vp.second, PlaceSearch.namedNearby(q, vp.first, 24_000.0, useGoogle = true))
                PlaceSearch.Result(places, r.googleError.takeIf { places.isEmpty() })
            }
            var places = answer.places
            if (places.isNotEmpty() && !offlineUsed) {
                val toIndex = places.take(40)
                scope.launch(Dispatchers.IO) { OfflineStore.indexPlaces(KiteApp.app, toIndex) }
            }
            if (places.isEmpty() && !offlineUsed) {
                val localHits = localSearch()
                if (localHits.isNotEmpty()) {
                    places = localHits
                    offlineUsed = true
                }
            }
            // A personal alias is a fallback, never a replacement for a provider result.
            val personalOnly = town == null && facility == null && places.isEmpty() && personalMatches.isNotEmpty()
            if (personalOnly) places = personalMatches
            else places = SmartMapQuery.branchesFirst(q, vp.first, places)
            val isFuel = OutdoorData.kind(q) == "fuel"
            if (isFuel) places = FuelPrices.rankedStations(places, user ?: vp.first)
            ensureActive()
            if (user != null) places = places.map { it.copy(distanceMeters = user.distanceTo(it.location)) }
            searching = false
            resultsTitle = title ?: q
            searchFuelQuotes = emptyMap()
            results = places
            if (places.isNotEmpty() && !offlineUsed && !settings.noGoogle) {
                enrichDiningPrices(places)
            }
            if (places.isNotEmpty() && !offlineUsed && (isFuel || places.any(FuelPrices::isStation))) {
                val fuelResults = places
                scope.launch(Dispatchers.IO) {
                    val quotes = FuelPrices.quotes(fuelResults)
                    if (quotes.isNotEmpty() && searchGeneration == gen) {
                        withContext(Dispatchers.Main) {
                            if (searchGeneration == gen) {
                                searchFuelQuotes = quotes
                                mapTick++
                            }
                        }
                    }
                }
            }
            if (places.isEmpty()) {
                notice = Connectivity.explain("No results for \"$q\" here. Try another word, or move the map.")
            } else if (offlineUsed) {
                notice = kt("Offline results from saved places and downloaded areas.", "Offline výsledky z uložených míst a stažených oblastí.")
            } else if (answer.googleError != null) {
                notice = "Google didn't answer, so these results are from OpenStreetMap."
            }
            val exactPersonal = personalMatches.firstOrNull()?.takeIf { pm ->
                personalOnly && !fromMap && places.size == 1 && (
                    Place.fold(pm.name) == Place.fold(q) ||
                        Place.fold(q) in setOf("home", "domu", "doma", "work", "prace", "praci")
                    )
            }
            val exactCity = places.firstOrNull()?.takeIf { top ->
                !fromMap &&
                    OutdoorData.kind(q) == null &&
                    CityBoundaryLookup.isGeographicCandidate(top) &&
                    (places.size == 1 || Place.fold(top.name.substringBefore(",")) == Place.fold(q))
            }
            if (exactPersonal != null) {
                select(exactPersonal, focus = true)
            } else if (exactCity != null) {
                select(exactCity, focus = true)
            } else {
                if (selected == null) detent = SheetDetent.HALF
                if (selected == null && places.isNotEmpty() && !fromMap) {
                    val filtered = visibleResults
                    if (filtered.isEmpty() && (smart.open || smart.rated)) {
                        notice = kt("No confirmed matches. Try removing a filter.", "Žádné potvrzené výsledky. Zkus odebrat filtr.")
                    }
                    frameSearchResults(filtered.ifEmpty { places })
                }
            }
        }
    }

    fun typed(text: String) {
        suggestTask?.cancel()
        providerSuggestions = emptyList()
        val q = text.trim()
        suggestedQuery = Place.fold(q)
        if (q.isEmpty() || MapLinks.looksLikeLink(q)) {
            suggestions = SuggestParser.Result()
            return
        }
        val user = userLatLng
        // 0ms instant local history & saved-place suggestions (even from 1 letter, e.g. "o" -> "Olomouc").
        val (localPlaces, localQueries) = settings.localHistoryMatches(q, user)
        suggestions = SuggestParser.Result(localPlaces, localQueries)
        if (q.length < 2) return
        val vp = viewport
        val searchSource = if (settings.noGoogle) SearchSource.OSM else settings.searchSource
        val osmOnly = searchSource == SearchSource.OSM
        val useBoth = searchSource == SearchSource.BOTH
        fun mergeWithLocal(onlinePlaces: List<Place>, onlineQueries: List<String>): SuggestParser.Result {
            providerSuggestions = SmartMapQuery.branchesFirst(q, vp.first, onlinePlaces)
            val mergedPlaces = PlaceSearch.suggestionsWithHistory(providerSuggestions, localPlaces)
            val mergedQueries = (onlineQueries + localQueries).distinctBy(Place::fold)
            return SuggestParser.Result(mergedPlaces, mergedQueries)
        }
        suggestTask = scope.launch {
            delay(if (Connectivity.online) 210 else 60)
            if (!Connectivity.online) {
                val localHits = withContext(Dispatchers.IO) { OfflineStore.searchLocal(KiteApp.app, q, user ?: vp.first) }
                ensureActive()
                suggestions = mergeWithLocal(localHits, emptyList())
                return@launch
            }
            if (osmOnly) {
                val answer = OpenPlaceSearch.suggestions(q, vp.first)
                ensureActive()
                val places = answer.places.ifEmpty {
                    withContext(Dispatchers.IO) { OfflineStore.searchLocal(KiteApp.app, q, user ?: vp.first) }
                }
                val withDist = if (user == null) places else places.map { it.copy(distanceMeters = user.distanceTo(it.location)) }
                suggestions = mergeWithLocal(withDist, answer.queries)
                return@launch
            }
            var places = emptyList<Place>()
            var queries = emptyList<String>()
            coroutineScope {
                val gJob = async {
                    runCatching { GoogleClient.shared.suggest(q, vp.first, vp.second ?: 20_000.0) }.getOrNull()
                }
                val osmJob = if (useBoth) async {
                    runCatching { withTimeoutOrNull(1_400L) { OpenPlaceSearch.suggestions(q, vp.first).places } }.getOrNull().orEmpty()
                } else null
                gJob.await()?.let {
                    places = it.places
                    queries = it.queries
                }
                val osmPlaces = osmJob?.await().orEmpty()
                if (osmPlaces.isNotEmpty()) {
                    places = OutdoorData.combine(places, osmPlaces)
                }
            }
            places = PlaceSearch.rank(q, vp.first, places)
            if (places.isEmpty()) Postcodes.lookup(q)?.let { places = listOf(it) }
            if (PlaceSearch.needsNearbyFallback(places, vp.first)) {
                val open = runCatching { Photon.search(q, vp.first, 8) }.getOrDefault(emptyList())
                places = PlaceSearch.withNearbyFallback(places, open, vp.first)
            }
            if (places.isEmpty()) {
                places = withContext(Dispatchers.IO) { OfflineStore.searchLocal(KiteApp.app, q, user ?: vp.first) }
            }
            ensureActive()
            if (user != null) places = places.map { it.copy(distanceMeters = user.distanceTo(it.location)) }
            suggestions = mergeWithLocal(places, queries)
        }
    }

    fun openKiteLink(link: KiteLinks.Target) {
        tab = AppTab.MAP
        when (link) {
            KiteLinks.Target.Map -> Unit
            is KiteLinks.Target.Search -> {
                val text = link.query
                when {
                    nav != null && text != null -> searchStops(text, named = OutdoorData.kind(text) == null)
                    nav != null -> addingStop = true
                    !isGuiding && text != null -> search(text)
                    !isGuiding -> { directions = null; searchPrompt++ }
                }
            }
            is KiteLinks.Target.Place -> {
                val place = Place("pin:${link.at.lat},${link.at.lng}", link.name ?: "Dropped pin", link.at, "pin")
                if (nav != null) showNavigationPlace(place)
                else if (link.directions) openDirections(place)
                else if (!isGuiding) {
                    directions = null
                    dropPin(link.at, place.name)
                }
            }
            is KiteLinks.Target.Shortcut -> settings.placeShortcuts.firstOrNull { it.id == link.id }?.let {
                if (nav != null) showNavigationPlace(it) else openDirections(it)
            }
            is KiteLinks.Target.Saved -> perform(LaunchKind.valueOf(link.name))
        }
    }

    /** A pasted Google Maps, Waze or Apple Maps link (or coordinates): show the spot it points at. */
    fun openLink(text: String) {
        KiteLinks.parse(text)?.let { openKiteLink(it); return }
        if (Link(text.trim()).scheme.equals("kite", ignoreCase = true)) return
        searchTask?.cancel()
        priceEnrichJob?.cancel()
        enrichingPrices = false
        suggestTask?.cancel()
        suggestedQuery = null
        suggestions = SuggestParser.Result()
        resetPlanRequests()
        selected = null
        directions = null
        results = emptyList()
        notice = null
        searching = true
        query = "Opening link…"
        searchTask = scope.launch {
            val target = runCatching { MapLinks.resolve(text) }.getOrNull()
            searching = false
            when (target) {
                is MapLinks.Target.Spot -> if (target.name != null) {
                    query = target.name!!
                    resolve(Place(id = "link:${target.at.lat},${target.at.lng}", name = target.name!!, location = target.at, source = "osm"))
                } else {
                    // Keep where it is in the box, not an empty "Where to?" as if nothing was found.
                    query = String.format(java.util.Locale.US, "%.5f, %.5f", target.at.lat, target.at.lng)
                    dropPin(target.at, "Shared location")
                }
                is MapLinks.Target.Search -> {
                    target.near?.let { n -> map?.moveCamera(CameraUpdateFactory.newLatLngZoom(org.maplibre.android.geometry.LatLng(n.lat, n.lng), 14.0)) }
                    search(target.text)
                }
                is MapLinks.Target.RoutePlan -> openGoogleRoute(target)
                null -> {
                    query = ""
                    notice = Connectivity.explain("Couldn't find a location in that link.")
                }
            }
        }
    }

    private suspend fun openGoogleRoute(plan: MapLinks.Target.RoutePlan) {
        if (isGuiding) {
            query = ""
            notice = "Finish guidance before opening a shared route."
            return
        }
        if (plan.waypoints.size > 8 || plan.transit && plan.waypoints.isNotEmpty()) {
            query = ""
            notice = "This route has more stops than the selected travel mode supports."
            return
        }
        searching = true
        try {
            var near = userLatLng ?: searchViewport(false).first
            val points = mutableListOf<Place>()
            val addresses = listOfNotNull(plan.origin) + plan.waypoints + plan.destination
            for (address in addresses) {
                val point = MapLinks.coordinates(address)?.let {
                    Place("pin:${it.lat},${it.lng}", address, it, "pin")
                } ?: Photon.search(address, near, limit = 4).firstOrNull()
                    ?: PlaceSearch.search(address, near, null, !settings.noGoogle).places.firstOrNull()
                currentCoroutineContext().ensureActive()
                if (point == null) {
                    query = ""
                    notice = "Couldn't locate ${address} from the shared route."
                    return
                }
                points += point
                near = point.location
            }
            query = ""
            if (isGuiding) return
            clearSearch()
            tab = AppTab.MAP
            val start = points.firstOrNull().takeIf { plan.origin != null }
            directions = DirectionsState(points.last(), mode = plan.mode, start = start,
                stops = points.drop(if (start == null) 0 else 1).dropLast(1), transit = plan.transit,
                smartEntranceEnabled = settings.autoSmartEntrance)
            detent = SheetDetent.HALF
            loadPlan()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            query = ""
            notice = Connectivity.explain("Couldn't open the shared route.")
        } finally {
            if (currentCoroutineContext().isActive) searching = false
        }
    }

    /** A place picked from the suggestions: show it now, then fill in its details from Google. */
    fun openSuggestion(place: Place) {
        suggestTask?.cancel()
        searchTask?.cancel()
        searching = false
        notice = null
        settings.addRecent(place.name)
        query = place.name
        results = emptyList()
        directions = null
        resolve(place)
    }

    fun setSearchSource(source: SearchSource) {
        val next = if (settings.noGoogle) SearchSource.OSM else source
        if (settings.searchSource == next) return
        settings.searchSource = next
        searchTask?.cancel()
        searching = false
        typed(query)
    }

    fun switchSearchSource(osmOnly: Boolean) {
        setSearchSource(if (osmOnly) SearchSource.OSM else SearchSource.BOTH)
    }

    fun backFromSearch() {
        if (selected != null && results.isNotEmpty()) closePlace() else clearSearch()
    }

    fun clearSearch() {
        closeTransitStop()
        boundaryJob?.cancel()
        highlightedArea = null
        submittedSearch = null
        searchCenter = null
        searchZoom = null
        canSearchHere = false
        searchTask?.cancel()
        priceEnrichJob?.cancel()
        enrichingPrices = false
        suggestTask?.cancel()
        suggestedQuery = null
        suggestions = SuggestParser.Result()
        query = ""
        results = emptyList()
        resultsTitle = ""
        priceFilter = null
        selected = null
        searching = false
        notice = null
    }

    var routePreviewCompact by mutableStateOf(false)
        private set
    var routePreviewHeaderDp by mutableFloatStateOf(220f)

    fun restoreRoutePreviewPanels() {
        routePreviewCompact = false
    }

    fun onUserMapGesture() {
        stopRouteReplay(restore = false)
        if (tab == AppTab.MAP && !isGuiding && directions?.let { !it.transit && !it.startRequested && it.route != null } == true &&
            profileRoute == null && stopSearch == null && !placingStop && placingEndpoint == null && !addingStop) {
            routePreviewCompact = true
        }
        if (tab == AppTab.MAP && !isGuiding && directions == null &&
            indoorView == null && streetView == null) {
            detent = browseDetentAfterMapGesture(detent, selected != null, results.isNotEmpty())
        }
        // Moving the map is looking around: an open stop card steps down to its strip above the map.
        if (transitStopInfo != null && transitDetail == null && detentUnderTransitStop == null && transitStopDetent != SheetDetent.PEEK) {
            transitStopDetent = SheetDetent.PEEK
        }
        if (transitStopInfo == null && transitDetail != null && transitDetailDetent != SheetDetent.PEEK) transitDetailDetent = SheetDetent.PEEK
    }

    private var placeResolveJob: Job? = null
    private var placeFocusUntil = 0L

    internal fun placeFocusDelay(): Long =
        (placeFocusUntil - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)

    var searchFuelQuotes by mutableStateOf<Map<String, FuelPrices.Quote>>(emptyMap())
    var homeEtaSeconds by mutableStateOf<Double?>(null); private set
    var workEtaSeconds by mutableStateOf<Double?>(null); private set
    private var commuteEtaAt = 0L
    private var commuteEtaFrom: LatLng? = null
    private var commuteEtaKey: String? = null
    private var commuteEtaJob: Job? = null

    fun refreshCommuteEtas() {
        val home = settings.home
        val work = settings.work
        if (!settings.quickCommuteChips || (home == null && work == null)) {
            homeEtaSeconds = null
            workEtaSeconds = null
            return
        }
        // Start immediately using cached last map position at 0 ms, then refine once live GPS arrives.
        val origin = userLatLng ?: LocationService.mapStartPosition() ?: return
        val mode = settings.defaultMode
        val hw = settings.avoidHighways
        val tolls = settings.avoidTolls
        val google = !settings.noGoogle
        val token = settings.activeMapboxToken
        val engine = settings.routeEngine(mode)
        val key = "${home?.id}|${work?.id}|$mode|$engine|$hw|$tolls"
        val now = android.os.SystemClock.elapsedRealtime()
        val moved = commuteEtaFrom?.distanceTo(origin) ?: Double.MAX_VALUE
        if (commuteEtaJob?.isActive == true && commuteEtaKey == key && moved < 500.0) return
        if (commuteEtaKey == key && now - commuteEtaAt < 180_000L && moved < 500.0) return
        commuteEtaJob?.cancel()
        commuteEtaKey = key
        commuteEtaFrom = origin
        commuteEtaAt = now - 165_000L // short 15 s retry cooldown if network fails; stamped to full 180 s on success
        commuteEtaJob = scope.launch(Dispatchers.IO) {
            suspend fun fastEtaTo(target: Place?): Double? {
                if (target == null) return null
                if (origin.distanceTo(target.location) < 120.0) return null
                if (engine != RouteEngine.GOOGLE && token != null && MapboxDirections.isPublicToken(token)) {
                    runCatching { MapboxDirections.etaSeconds(origin, target.location, hw, tolls, token, mode) }
                        .getOrNull()?.let { return it }
                }
                if (google) {
                    runCatching {
                        GoogleClient.shared.directions(origin, target.location, mode, hw, tolls).minOfOrNull { it.durationSeconds }
                    }.getOrNull()?.let { return it }
                }
                return runCatching {
                    OSRM.route(origin, target.location, mode).minOfOrNull { it.durationSeconds }
                }.getOrNull()
            }
            if (home != null) launch {
                val sec = fastEtaTo(home)
                if (sec != null) commuteEtaAt = android.os.SystemClock.elapsedRealtime()
                withContext(Dispatchers.Main) { if (commuteEtaKey == key) homeEtaSeconds = sec }
            } else withContext(Dispatchers.Main) { homeEtaSeconds = null }
            if (work != null) launch {
                val sec = fastEtaTo(work)
                if (sec != null) commuteEtaAt = android.os.SystemClock.elapsedRealtime()
                withContext(Dispatchers.Main) { if (commuteEtaKey == key) workEtaSeconds = sec }
            } else withContext(Dispatchers.Main) { workEtaSeconds = null }
        }
    }

    internal var preloadPlaceViewport: ((LatLng, Double) -> Unit)? = null

    private var placeTiltDuration = 440

    fun select(place: Place, focus: Boolean = true) {
        closeTransitStop()
        placeResolveJob?.cancel()
        val p = if (place.distanceMeters != null) place else userLatLng?.let {
            place.copy(distanceMeters = it.distanceTo(place.location))
        } ?: place
        val isGeo = CityBoundaryLookup.isGeographicCandidate(p)
        val m = map?.takeIf { focus }
        val camera = m?.let { visibleCamera?.invoke() ?: it.cameraPosition }
        val zoom = if (camera == null) 0.0 else if (isGeo) {
            val category = Place.fold(p.category.orEmpty()).replace('_', ' ')
            val broadArea = listOf("country", "continent", "province", "region", "state", "kraj", "okres", "zeme", "stat")
                .any { it in category.split(' ') }
            if (broadArea) camera.zoom.coerceIn(5.0, 9.0) else camera.zoom.coerceIn(12.65, 13.3)
        } else {
            max(MapCam.zoomFor(520.0, p.location.lat, mapWidthDp), min(camera.zoom, 19.0))
        }
        val duration = if (camera == null) 0 else MapCam.placeDuration(
            camera.target?.kite()?.distanceTo(p.location) ?: 0.0, zoom - camera.zoom)
        val tiltPlace = settings.tiltPlacePreview && !isGeo && !isGuiding
        val animationMillis = when {
            settings.reducedMotion -> 0
            camera != null && !isGeo && (camera.target?.kite()?.distanceTo(p.location) ?: Double.MAX_VALUE) < 800 ->
                duration.coerceAtMost(if (settings.standardMap && settings.activeMapboxToken != null) 225 else 290)
            else -> duration
        }
        if (tiltPlace && camera != null && kotlin.math.abs(camera.tilt - 42.0) > 0.5) placeTiltDuration = animationMillis
        placeFocusUntil = android.os.SystemClock.elapsedRealtime() + animationMillis
        selected = p
        boundaryJob?.cancel()
        highlightedArea = null
        if (isGeo) {
            boundaryJob = scope.launch {
                val boundary = withContext(Dispatchers.IO) {
                    CityBoundaryLookup.fetch(p.name, p.location, p.id, p.address)
                } ?: return@launch
                ensureActive()
                val cur = selected
                if (cur != null && (directions == null || directions?.destination?.id == cur.id) &&
                    (cur.id == p.id || (CityBoundaryLookup.isGeographicCandidate(cur) && Place.fold(cur.name) == Place.fold(p.name)))) {
                    highlightedArea = boundary
                    mapTick++
                    val span = LatLng(boundary.bounds.s, boundary.bounds.w).distanceTo(LatLng(boundary.bounds.n, boundary.bounds.e))
                    if (span > 65_000 && android.os.SystemClock.elapsedRealtime() <= placeFocusUntil + 900 &&
                        !glide.mapTouched) {
                        frame(
                            listOf(
                                LatLng(boundary.bounds.s, boundary.bounds.w),
                                LatLng(boundary.bounds.n, boundary.bounds.e),
                            ),
                            bottomFraction = 0.36f, flat = true, marginZoom = 0.25,
                            duration = if (settings.reducedMotion) 0 else 420,
                        )
                    }
                }
            }
        }
        detent = SheetDetent.HALF
        if (m != null && camera != null) {
            browseFollowing = false
            val targetCam = CameraPosition.Builder(camera).target(p.location.ml()).zoom(zoom)
                .tilt(if (tiltPlace) 42.0 else browsePitch)
                .bearing(if (browseLook == MapLook.NORTH) 0.0 else camera.bearing).build()
            val pad = intArrayOf(0, 120, 0, (mapHeightDp * 0.49f).toInt())
            val mapboxActive = settings.standardMap && settings.activeMapboxToken != null
            if (!mapboxActive && animationMillis > 0) {
                // Give Compose 2 frames to launch the card opening animation cleanly before easing MapLibre camera.
                scope.launch {
                    delay(32L)
                    if (selected?.id == p.id && !glide.mapTouched) {
                        MapCam.animate(m, targetCam, padding = pad, ms = animationMillis, native = nativeCamera)
                    }
                }
            } else {
                MapCam.animate(m, targetCam, padding = pad, ms = animationMillis, native = nativeCamera)
            }
        }
        if (m != null && camera != null && !(settings.standardMap && settings.activeMapboxToken != null)) scope.launch {
            delay(animationMillis.toLong())
            if (selected?.id == p.id && !glide.mapTouched) preloadPlaceViewport?.invoke(p.location, zoom)
        }
        scope.launch {
            delay(100)
            settings.addRecentPlace(place)
        }
        placePriceJob?.cancel()
        maybeFetchPlacePrice(p)
    }

    private fun maybeFetchPlacePrice(p: Place, force: Boolean = false) {
        if (settings.noGoogle || p.featureId == null || (!force && (p.priceText != null || p.priceLevel != null)) || !isDiningPlace(p)) return
        val targetId = p.id
        val fid = p.featureId
        placePriceJob?.cancel()
        placePriceJob = scope.launch {
            val (text, level, avg) = withContext(Dispatchers.IO) {
                GoogleClient.shared.placePrice(p)
            } ?: return@launch
            ensureActive()
            val cur = selected ?: return@launch
            if (cur.id == targetId || cur.featureId == fid) {
                selected = cur.copy(
                    priceText = text ?: cur.priceText,
                    priceLevel = level ?: cur.priceLevel,
                    avgPricePerPerson = avg ?: cur.avgPricePerPerson,
                )
            }
        }
    }

    internal fun isDiningPlace(place: Place): Boolean {
        if (FuelPrices.isStation(place)) return false
        val hay = Place.fold("${place.category.orEmpty()} ${place.name}")
        return listOf(
            "restaurant", "restaurace", "bistro", "cafe", "kavarna", "coffee",
            "pizza", "pizzerie", "burger", "sushi", "pub", "hospoda", "bar",
            "bakery", "pekarna", "cukrarna", "fast food", "steak", "kebab",
            "ramen", "thai", "indick", "cinsk", "grill", "pivovar", "tavern",
            "diner", "eatery", "jidelna", "food", "gastro", "hostinec", "krcma",
        ).any { it in hay }
    }

    private fun enrichDiningPrices(sourceList: List<Place>) {
        val candidates = sourceList.filter {
            it.featureId != null && it.priceText == null && it.priceLevel == null && isDiningPlace(it)
        }.take(15)
        if (candidates.isEmpty()) return
        priceEnrichJob?.cancel()
        enrichingPrices = true
        priceEnrichJob = scope.launch {
            try {
                val updates = java.util.concurrent.ConcurrentHashMap<String, Triple<String?, Int?, Int?>>()
                fun applyUpdates() {
                    if (updates.isEmpty()) return
                    val currentIds = results.mapTo(HashSet()) { it.id }
                    if (sourceList.none { it.id in currentIds }) return
                    results = results.map { item ->
                        val info = updates[item.id] ?: return@map item
                        item.copy(
                            priceText = info.first ?: item.priceText,
                            priceLevel = info.second ?: item.priceLevel,
                            avgPricePerPerson = info.third ?: item.avgPricePerPerson,
                        )
                    }
                    selected?.let { cur ->
                        val info = updates[cur.id]
                        if (info != null) {
                            selected = cur.copy(
                                priceText = info.first ?: cur.priceText,
                                priceLevel = info.second ?: cur.priceLevel,
                                avgPricePerPerson = info.third ?: cur.avgPricePerPerson,
                            )
                        }
                    }
                    mapTick++
                }
                val dirty = java.util.concurrent.atomic.AtomicInteger(0)
                coroutineScope {
                    for (place in candidates) {
                        launch(Dispatchers.IO) {
                            val info = priceEnrichGate.withPermit {
                                GoogleClient.shared.placePrice(place)
                            } ?: return@launch
                            updates[place.id] = info
                            if (dirty.incrementAndGet() % 3 == 0) {
                                withContext(Dispatchers.Main) { applyUpdates() }
                            }
                        }
                    }
                }
                applyUpdates()
            } finally {
                enrichingPrices = false
            }
        }
    }

    fun closePlace(restoreViewport: Boolean = true) {
        placeResolveJob?.cancel()
        boundaryJob?.cancel()
        highlightedArea = null
        val wasTilted = settings.tiltPlacePreview && selected?.let { !CityBoundaryLookup.isGeographicCandidate(it) } == true
        selected = null
        if (wasTilted && !isGuiding && (!restoreViewport || results.isEmpty())) {
            map?.let { m ->
                val camera = visibleCamera?.invoke() ?: m.cameraPosition
                MapCam.animate(m, CameraPosition.Builder(camera).tilt(browsePitch).build(),
                    ms = if (settings.reducedMotion) 0 else placeTiltDuration, native = nativeCamera, keepPadding = true)
            }
        }
        if (results.isNotEmpty()) {
            detent = SheetDetent.HALF
            if (!restoreViewport) return
            frameSearchResults(results, if (wasTilted) placeTiltDuration else 360)
        } else {
            query = ""
            suggestions = SuggestParser.Result()
        }
    }

    private fun frameSearchResults(places: List<Place>, duration: Int = 360) {
        val anchor = searchCenter
        val nearestToAnchor = if (anchor != null) places.minOfOrNull { anchor.distanceTo(it.location) } ?: Double.MAX_VALUE else Double.MAX_VALUE
        if (anchor != null && places.size > 1 && nearestToAnchor <= 35_000.0) {
            val byAnchor = places.sortedBy { anchor.distanceTo(it.location) }
            val tight = byAnchor.take(6).filter { anchor.distanceTo(it.location) <= 8_000.0 }
            val cluster = when {
                tight.size >= 2 -> tight
                else -> byAnchor.take(6).filter { anchor.distanceTo(it.location) <= 18_000.0 }
                    .ifEmpty { byAnchor.take(3) }
            }
            // Mirror every point across the user's pre-search center so MapCam.fit zooms out symmetrically
            // from where the user was looking instead of jumping away to a remote cluster midpoint.
            val symmetric = buildList(cluster.size * 2 + 1) {
                add(anchor)
                for (p in cluster) {
                    add(p.location)
                    val mirrorLat = (2.0 * anchor.lat - p.location.lat).coerceIn(-85.0, 85.0)
                    val mirrorLng = ((2.0 * anchor.lng - p.location.lng + 540.0) % 360.0) - 180.0
                    add(LatLng(mirrorLat, mirrorLng))
                }
            }
            frame(symmetric, flat = true, duration = if (settings.reducedMotion) 0 else duration)
            return
        }
        val first = places.firstOrNull()?.location ?: return
        val tight = places.take(6).filter { first.distanceTo(it.location) <= 8_000.0 }
        val cluster = if (tight.size >= 2 || places.size == 1) tight
        else places.take(6).filter { first.distanceTo(it.location) <= 18_000.0 }.ifEmpty { listOf(places.first()) }
        frame(cluster.map { it.location }, flat = true, duration = if (settings.reducedMotion) 0 else duration)
    }

    /** A tap on a place the basemap draws: look it up on Google by name at that spot. */
    fun resolveTapped(name: String, point: LatLng, category: String?, source: String) {
        resolve(Place(id = "tap:${point.lat},${point.lng}", name = name, location = point, source = source, category = category))
    }

    /** Show [placeholder] right away, then swap in Google's full place found at the same spot. */
    private fun resolve(placeholder0: Place) {
        val point = placeholder0.location
        val placeholder = placeholder0.copy(distanceMeters = userLatLng?.distanceTo(point))
        val zoom = visibleCamera?.invoke()?.zoom ?: map?.cameraPosition?.zoom
        select(placeholder, focus = !placeholder.id.startsWith("tap:") || zoom?.let { it < 15.2 } == true)
        if (settings.noGoogle || settings.osmOnlySearch && placeholder.source == "osm") return
        val q = listOfNotNull(placeholder.name, placeholder.address).joinToString(" ")
        val pid = placeholder.id
        placeResolveJob = scope.launch {
            delay(70L)
            val found = runCatching { GoogleClient.shared.search(q, point, 1_000.0, pages = 1) }.getOrDefault(emptyList())
            ensureActive()
            if (selected?.id != pid) return@launch
            // The same place by name too, not just the nearest: a café next door mustn't take its place.
            val best = found.filter { it.location.distanceTo(point) < 150 && similarNames(it.name, placeholder.name) }
                .minByOrNull { it.location.distanceTo(point) } ?: return@launch
            var b = best
            if (pid.startsWith("tap:")) b = b.copy(location = point)
            b = b.copy(distanceMeters = userLatLng?.distanceTo(b.location))
            selected = b
            maybeFetchPlacePrice(b)
            settings.addRecentPlace(b)
        }
    }

    /**
     * A saved place: its "Open · Closes 10 pm" was true the day it was saved, not now. Show it
     * without that, then fill in today's from Google (left out with no internet).
     */
    fun openSaved(saved: Place) {
        val p = saved.copy(statusText = null, openNow = null)
        select(p)
        if (settings.noGoogle) return
        val q = listOfNotNull(p.name, p.address).joinToString(" ")
        scope.launch {
            val found = runCatching { GoogleClient.shared.search(q, p.location, 1_000.0, pages = 1) }.getOrDefault(emptyList())
            val fresh = found.firstOrNull { it.location.distanceTo(p.location) < 150 && similarNames(it.name, p.name) } ?: return@launch
            if (selected?.id == p.id) {
                val updated = selected?.copy(
                    statusText = fresh.statusText,
                    openNow = fresh.openNow,
                    hours = fresh.hours,
                    permanentlyClosed = fresh.permanentlyClosed,
                    priceText = fresh.priceText ?: selected?.priceText,
                    priceLevel = fresh.priceLevel ?: selected?.priceLevel,
                    avgPricePerPerson = fresh.avgPricePerPerson ?: selected?.avgPricePerPerson,
                    rating = fresh.rating ?: selected?.rating,
                    reviewCount = fresh.reviewCount ?: selected?.reviewCount,
                )
                selected = updated
                if (updated != null && isDiningPlace(updated)) maybeFetchPlacePrice(updated, force = true)
            }
        }
    }

    /** "Costa" and "Costa Coffee", "St Mary's Church" and "St. Mary's": every word of one name is in the other. */
    private fun similarNames(a: String, b: String): Boolean {
        fun words(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "").split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        val x = words(a); val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return false
        // Whole words, so "Costa" isn't "Costas" and "Royal Hotel" isn't "Royal Cafe".
        return y.containsAll(x) || x.containsAll(y)
    }

    // My places

    /** A home-screen shortcut: directions home or to work, or back to the car. */
    fun perform(kind: LaunchKind) {
        scope.launch {
            repeat(20) { if (userLatLng == null) delay(250) }
            val target = when (kind) {
                LaunchKind.HOME -> settings.home
                LaunchKind.WORK -> settings.work
                LaunchKind.CAR -> settings.parking
            }
            if (target == null) {
                if (kind == LaunchKind.CAR) { nav?.say("No parking spot saved yet.") ?: run { notice = "No parking spot saved yet. Tap P on the map when you park." } }
                // Mid-drive, keep the trip going: a picker on top of it, cancelled, would lose it.
                else if (nav != null) nav?.say("No ${if (kind == LaunchKind.HOME) "home" else "work"} address saved yet. Set it in Saved after this drive.")
                else picking = if (kind == LaunchKind.HOME) PickKind.HOME else PickKind.WORK
                return@launch
            }
            // Only now that there's somewhere to go does the current drive end.
            if (isGuiding) endNavigation()
            openDirections(target, if (kind == LaunchKind.CAR) TravelMode.WALK else settings.defaultMode)
        }
    }

    /** Home, work, the parked car or a saved place, by id, for a tap on its map icon. */
    fun myPlace(id: String): Place? =
        listOfNotNull(settings.home, settings.work, settings.parking).firstOrNull { it.id == id } ?: settings.saved.firstOrNull { it.id == id }

    fun nameNewShortcut(place: Place) {
        shortcutDraft = place.copy(id = "shortcut:" + java.util.UUID.randomUUID())
    }

    fun setHome(p: Place?) {
        settings.home = p?.copy(distanceMeters = null)
        if (p != null) notice = "Saved as your home."
    }

    fun setWork(p: Place?) {
        settings.work = p?.copy(distanceMeters = null)
        if (p != null) notice = "Saved as your work."
    }

    /** Remember where the car is: here, now, with the street name when one is found. */
    fun saveParking() {
        val me = userLatLng ?: run {
            notice = if (location.denied) "Location is off for Kite. Turn it on in Settings to save where you parked."
            else "Still finding your location. Try again in a moment."
            return
        }
        val p = Place(id = "parking:${System.currentTimeMillis() / 1000}", name = "Parked car", location = me, source = "osm",
            category = "Parked at ${Fmt.time(java.util.Date())}")
        settings.parking = p
        notice = "Parking spot saved. Tap the P button to find your car."
        scope.launch {
            val found = Photon.reverse(me) ?: return@launch
            if (settings.parking?.id != p.id) return@launch
            settings.parking = settings.parking?.copy(address = listOfNotNull(found.name, found.address).joinToString(", "))
        }
    }

    fun clearParking() {
        if (selected?.id == settings.parking?.id) selected = null
        settings.parking = null
    }

    /** Long press: a dropped pin with the address there. */
    fun dropPin(point: LatLng, name: String = "Dropped pin") {
        val pin = Place(id = "pin:${point.lat},${point.lng}", name = name, location = point, source = "osm",
            category = String.format(java.util.Locale.US, "%.5f, %.5f", point.lat, point.lng))
        select(pin)
        scope.launch {
            val found = Photon.reverse(point) ?: return@launch
            if (selected?.id != pin.id) return@launch
            selected = pin.copy(address = listOfNotNull(found.name, found.address).joinToString(", "))
        }
    }

    // Directions

    private fun clearUnrelatedArea(destination: Place) {
        if (selected?.id == destination.id) return
        boundaryJob?.cancel()
        boundaryJob = null
        highlightedArea = null
    }

    fun openDirections(
        place: Place,
        mode: TravelMode = settings.defaultMode,
        startNow: Boolean = false,
        engineOverride: RouteEngine? = null,
        avoidTollsOverride: Boolean? = null,
        avoidHighwaysOverride: Boolean? = null,
    ) {
        discardTransitHistory()
        closeTransitStop()
        closeDeparturePreview(restorePlace = false)
        if (isGuiding) return
        endCruise()
        closeStopSearch(restore = false)
        addingStop = false
        tab = AppTab.MAP
        if (resumeOffer != null) dismissResume()
        resetPlanRequests()
        openedPlan = null
        openedPlanGone = false
        planReturnTab = null
        resultsRevealTick = 0
        val useHere = startNow || userLatLng?.distanceTo(place.location)?.let { it < 350_000.0 } != false
        clearUnrelatedArea(place)
        directions = DirectionsState(
            destination = place,
            mode = mode,
            startRequested = startNow,
            useCurrentOrigin = useHere,
            smartEntranceEnabled = settings.autoSmartEntrance,
            engineOverride = engineOverride,
            avoidTollsOverride = avoidTollsOverride,
            avoidHighwaysOverride = avoidHighwaysOverride,
        )
        outingDirectionsActive = false
        detent = SheetDetent.PEEK
        if (!useHere) frame(listOf(place.location), bottomFraction = 0.25f, top = 148)
        else if (startNow) startFix?.let(::centerForNavigationStart)
        else navigationFix?.coord?.let { here ->
            // Use the endpoints as a quick opening overview centered cleanly above the compact PEEK card.
            if (here.distanceTo(place.location) >= 100)
                frame(listOf(here, place.location), bottomFraction = 0.25f, top = 148,
                    flat = true, marginZoom = 0.48, duration = 560)
        }
        loadPlan()
    }

    /** With [back], a route opened from another tab is closed and the app returns there, as the Back button does. */
    fun closeDirections(back: Boolean = false) {
        stopRouteReplay(restore = false)
        outingDirectionsActive = false
        addingStop = false
        placingStop = false
        stopPinWasFollowing = false
        clearStopDraft()
        closeStopSearch(restore = false)
        resetPlanRequests()
        directions = null
        transitStepPreview = null
        showSteps = false
        selected?.let { select(it) }
        val returnTo = if (back) planReturnTab else null
        openedPlan = null
        openedPlanGone = false
        planReturnTab = null
        returnTo?.let { tab = it }
    }

    fun reverseDirections() {
        if (directions?.missingOrigin == true) {
            pickingOrigin = true
            return
        }
        directions?.let { reorderPlan(it.orderedPlaces().asReversed()) }
    }

    fun moveWaypoint(index: Int, step: Int) {
        val places = directions?.orderedPlaces()?.toMutableList() ?: return
        val target = index + step
        if (index !in places.indices || target !in places.indices) return
        val item = places.removeAt(index)
        places.add(target, item)
        reorderPlan(places)
    }

    private fun reorderPlan(places: List<Place?>) {
        val d = directions ?: return
        if (places.size < 2) return
        val middle = places.drop(1).dropLast(1)
        val snap = if (middle.any { it == null }) currentWaypoint() ?: return else null
        val orderedStops = middle.mapNotNull { it ?: snap }
        val from = places.first()
        val to = places.last()
        val updated = if (to == null && from != null) {
            d.copy(destination = from, reversed = true, start = null, stops = orderedStops.asReversed(), stopsOptimized = false)
        } else if (to != null) {
            d.copy(destination = to, reversed = false, start = from, stops = orderedStops, stopsOptimized = false)
        } else return
        directions = updated
        reloadRoutes()
    }

    private fun currentWaypoint(): Place? = userLatLng?.let {
        Place("waypoint:${it.lat},${it.lng}", "Your location", it, "pin")
    }

    fun routePlan(name: String, trip: TransitTrip? = directions?.pickedTrip): SavedPlan? {
        val d = directions?.takeUnless { it.missingOrigin } ?: return null
        val points = d.orderedPlaces().map { it ?: currentWaypoint() ?: return null }
        return SavedPlan(name.trim().ifEmpty { "${points.first().name} → ${points.last().name}" }, points, d.mode, transit = d.transit,
            transitDeparture = trip?.depart, transitLines = trip?.savedLineKeys().orEmpty(), offlineTrip = trip.takeIf { d.transit })
    }

    // ── Saved routes ──

    /** The saved trip opened from Saved: its journey opens by itself and stays open across the refresh. */
    var openedPlan by mutableStateOf<SavedPlan?>(null)
        private set
    /** True when the saved trip that was opened is no longer among the connections found. */
    var openedPlanGone by mutableStateOf(false)
        private set
    /** The tab to come back to when a route opened from another tab is closed. */
    private var planReturnTab: AppTab? = null
    /**
     * Bumped to ask the alternatives list to scroll to the connection that is picked. Not a
     * state: the list reads it when it is composed, which is the moment it should scroll.
     */
    var resultsRevealTick = 0

    /** The places the route on screen goes through, as planned right now. */
    private fun plannedPoints(): List<Place>? =
        directions?.takeUnless { it.missingOrigin }?.orderedPlaces()?.map { it ?: currentWaypoint() ?: return null }

    /** The saved entries that are this very trip, whatever a delay did to its times. */
    fun savedTrips(trip: TransitTrip): List<SavedPlan> {
        val points = plannedPoints() ?: return emptyList()
        return settings.savedPlans.filter { it.showsTrip(trip, points) }
    }

    fun isTripSaved(trip: TransitTrip): Boolean = savedTrips(trip).isNotEmpty()

    /**
     * Puts the trip in Saved unless the same connection is there already: tapping twice, or
     * saving again after a delay moved its times, never makes a second entry. Returns whether
     * it was added.
     */
    fun saveTransitPlan(trip: TransitTrip): Boolean {
        val plan = routePlan("", trip) ?: return false
        if (settings.savedPlans.any { it.showsTrip(trip, plan.points) }) return false
        settings.savedPlans = listOf(plan) + settings.savedPlans
        return true
    }

    /** Puts a named route in Saved unless the same one is there already. Returns whether it was added. */
    fun savePlan(plan: SavedPlan): Boolean {
        if (settings.savedPlans.any { it.samePlanAs(plan) }) return false
        settings.savedPlans = listOf(plan) + settings.savedPlans
        return true
    }

    fun saveRoadPlan(plan: SavedPlan): Boolean = savePlan(plan)

    fun removePlans(ids: Set<String>) {
        if (ids.isEmpty()) return
        settings.savedPlans = settings.savedPlans.filter { it.id !in ids }
    }

    fun openGpxUri(context: android.content.Context, uri: android.net.Uri) {
        scope.launch(Dispatchers.IO) {
            val xml = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }.getOrNull()
            withContext(Dispatchers.Main) {
                val ok = xml != null && openGpxTrack(xml)
                if (!ok) {
                    android.widget.Toast.makeText(
                        context,
                        kt("Could not open GPX track.", "Nepodařilo se načíst GPX trasu."),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    fun openGpxTrack(xml: String, preferredMode: TravelMode = settings.defaultMode): Boolean {
        val track = GpxParser.parse(xml) ?: return false
        val startAt = track.points.first()
        val endAt = track.points.last()
        val startPlace = Place("gpx:start:${startAt.lat},${startAt.lng}", kt("Start", "Start"), startAt, "gpx")
        val endPlace = Place("gpx:end:${endAt.lat},${endAt.lng}", track.name, endAt, "gpx")
        val mode = preferredMode
        val routes = mapOf(
            TravelMode.DRIVE to listOf(GpxParser.toRoute(track, TravelMode.DRIVE)),
            TravelMode.BIKE to listOf(GpxParser.toRoute(track, TravelMode.BIKE)),
            TravelMode.WALK to listOf(GpxParser.toRoute(track, TravelMode.WALK)),
        )
        tab = AppTab.MAP
        clearSearch()
        closeStopSearch(restore = false)
        addingStop = false
        resetPlanRequests()
        directions = DirectionsState(
            destination = endPlace,
            mode = mode,
            start = startPlace,
            routes = routes,
            selected = 0,
            transit = false,
            smartEntranceEnabled = settings.autoSmartEntrance,
        )
        detent = SheetDetent.HALF
        frameRoute()
        return true
    }

    fun openSavedPlan(plan: SavedPlan, fromOuting: Boolean = false, returnTo: AppTab? = null) {
        planReturnTab = returnTo
        // Only a saved trip opened from a tab of the dock opens on its journey. An outing staged
        // on the map, or a plan a reminder leads to, opens as it always did.
        openedPlan = plan.takeIf { returnTo != null && it.transit && it.offlineTrip != null }
        openedPlanGone = false
        resultsRevealTick = 0
        tab = AppTab.MAP
        clearSearch()
        closeStopSearch(restore = false)
        addingStop = false
        resetPlanRequests()
        outingDirectionsActive = fromOuting
        val first = plan.points.first()
        val now = System.currentTimeMillis()
        val departure = plan.transitDeparture?.takeIf { it > now }
        directions = DirectionsState(plan.points.last(), mode = plan.mode,
            stops = plan.points.drop(1).dropLast(1), start = first, transit = plan.transit,
            smartEntranceEnabled = settings.autoSmartEntrance,
            transitTime = departure?.let { max(now, it - 60_000) },
            preferredTransitLines = plan.transitLines.takeIf { departure != null }.orEmpty(),
            trips = if (plan.transit && plan.offlineTrip != null) listOf(plan.offlineTrip) else null,
            transitSource = if (plan.transit && plan.offlineTrip != null) "offline" else null)
        detent = SheetDetent.PEEK
        // Immediately frame all trip stops centered on the map above the compact PEEK card.
        val coords = plan.points.map { it.location }.filter { it.isWebMercatorCoordinate() }
        if (coords.isNotEmpty()) {
            frame(coords, bottomFraction = 0.25f, top = 148, flat = true,
                duration = if (settings.reducedMotion) 0 else 620, singlePointZoom = 14.5)
        }
        if (plan.transit && plan.offlineTrip != null && (fromOuting || !Connectivity.online)) {
            frameRoute()
        } else {
            loadPlan()
        }
    }

    /** Stages a measured AI outing directly onto the live map (supporting Walk, Drive, Bike, AND multi-stop MHD). */
    internal fun openOutingOnMap(measured: OutingPlanner.Measured) {
        lastOutingPlan = measured
        openSavedPlan(measured.savedPlan(), fromOuting = true)
    }

    /**
     * Launches full turn-by-turn navigation directly from an AI outing plan:
     * Walk/Drive/Bike start standard navigation; MHD launches full TransitGuidance
     * (walking to boarding stop -> live boarding -> ride + Phase 2 "Ujel mi spoj").
     */
    internal fun startOutingNavigation(measured: OutingPlanner.Measured) {
        outingSheetOpen = false
        outingAutoSubmit = false
        lastOutingPlan = measured
        if (measured.draft.transitMode) {
            val firstLegTrip = measured.visits.firstOrNull()?.transitTrip
                ?: measured.finishTransitTrip
                ?: measured.combinedTransitTrip
            val firstTarget = measured.visits.firstOrNull()?.candidate?.place ?: measured.draft.finish
            if (firstLegTrip != null && firstTarget != null && firstLegTrip.rides.isNotEmpty()) {
                startTransitRescueNavigation(firstLegTrip, firstTarget)
                return
            }
            if (firstTarget != null) {
                openSavedPlan(measured.savedPlan(), fromOuting = true)
                return
            }
        }
        openSavedPlan(measured.savedPlan(), fromOuting = true)
        startNavigation()
    }

    /**
     * 1-tap transit navigation launcher (used by AI "Ujel mi spoj" rescue and AI Trip Planner MHD mode):
     * ensures walking turn-by-turn guidance from live GPS straight to the exact boarding platform,
     * then seamlessly continues with MHD boarding & ride tracking (including Phase 2's "Ujel mi spoj").
     */
    fun startTransitRescueNavigation(trip: TransitTrip, destination: Place) {
        if (trip.legs.isEmpty()) return
        val here = userLatLng
        val firstRide = trip.rides.firstOrNull()
        val boardAt = firstRide?.calls?.firstOrNull()?.at ?: firstRide?.path?.firstOrNull()
        val readyTrip = if (here != null && boardAt != null && !trip.legs.first().isWalk && here.distanceTo(boardAt) > 25.0) {
            val walkDist = here.distanceTo(boardAt)
            val walkSecs = (walkDist / 1.35).coerceAtLeast(25.0)
            val now = System.currentTimeMillis()
            val walkLeg = TransitLeg(
                isWalk = true,
                mode = "WALK",
                fromName = kt("My location", "Moje poloha"),
                toName = firstRide?.fromName?.ifBlank { kt("Transit stop", "Zastávka MHD") } ?: kt("Transit stop", "Zastávka MHD"),
                depart = now,
                arrive = now + (walkSecs * 1000.0).toLong(),
                durationSeconds = walkSecs,
                distanceMeters = walkDist,
                path = listOf(here, boardAt),
            )
            trip.copy(legs = listOf(walkLeg) + trip.legs)
        } else trip

        tab = AppTab.MAP
        closeTransitStop()
        clearSearch()
        closeStopSearch(restore = false)
        if (isGuiding) endNavigation()
        resetPlanRequests()
        directions = DirectionsState(
            destination = destination,
            mode = TravelMode.WALK,
            transit = true,
            trips = listOf(readyTrip),
            trip = 0,
            transitSource = readyTrip.provider.wire,
        )
        startTransitNavigation()
    }

    fun setMode(m: TravelMode) {
        val d = directions ?: return
        if (!d.transit && d.mode == m) return
        edit { it.copy(transit = false, mode = m, selected = 0, startRequested = false, readyToStartRouteId = null) }
        if (m !in d.routes && m !in d.loading) loadPlan()
        frameRoute()
    }

    var voiceAssistantOpen by mutableStateOf(false)
    var outingSheetOpen by mutableStateOf(false)
    var outingInitialPrompt by mutableStateOf("")
    var outingAutoSubmit by mutableStateOf(false)
    internal var lastOutingPlan by mutableStateOf<OutingPlanner.Measured?>(null)
    var outingDirectionsActive by mutableStateOf(false)
    var navStopPreview by mutableStateOf<Place?>(null)
    var navOverview by mutableStateOf(false)

    fun clearOutingPlan() {
        lastOutingPlan = null
        outingDirectionsActive = false
    }

    fun openOutingPlanner(prompt: String = "", autoSubmit: Boolean = false) {
        if (AssistantSettings.session == null) {
            notice = kt("Set up an AI API key in Settings first.", "Nejdřív nastav AI API klíč v Nastavení.")
            return
        }
        tab = AppTab.MAP
        outingInitialPrompt = prompt
        outingAutoSubmit = autoSubmit && prompt.isNotBlank()
        outingSheetOpen = true
    }

    fun closeOutingPlanner() {
        outingSheetOpen = false
        outingAutoSubmit = false
    }

    /** Resolves personal shortcuts (Home, Work, Parking, custom shortcuts, saved places) before network search. */
    internal fun resolvePersonalVoicePlace(
        query: String,
        home: Place? = settings.home,
        work: Place? = settings.work,
        parking: Place? = settings.parking,
        shortcuts: List<Place> = settings.placeShortcuts,
        saved: List<Place> = settings.saved,
        favoriteStops: List<Place> = settings.favoriteStops,
    ): Place? {
        val folded = Place.fold(query).trim()
        if (folded.isEmpty()) return null
        val homeAliases = setOf("home", "my home", "domu", "domov", "doma", "moje doma", "k domu", "dom")
        val workAliases = setOf("work", "my work", "office", "prace", "do prace", "v praci", "kancelar", "zamestnani")
        val parkingAliases = setOf("parking", "parked car", "my car", "car", "zaparkovane auto", "moje auto", "kde mam auto", "auto")
        if (folded in homeAliases) return home
        if (folded in workAliases) return work
        if (folded in parkingAliases) return parking
        val personal = buildList {
            addAll(shortcuts)
            home?.let(::add)
            work?.let(::add)
            parking?.let(::add)
            addAll(saved)
            addAll(favoriteStops)
        }.distinctBy(Place::id)
        // Exact folded name match first, then substring match
        personal.firstOrNull { Place.fold(it.name) == folded }?.let { return it }
        if (folded.length >= 3) {
            personal.firstOrNull {
                val fn = Place.fold(it.name)
                fn.contains(folded) || folded.contains(fn) && fn.length >= 3
            }?.let { return it }
        }
        return null
    }

    /** Resolves the top matching place for Voice AI commands without disrupting the UI until found. */
    suspend fun voiceResolvePlace(query: String): Place? {
        val clean = query.trim()
        if (clean.isEmpty()) return null
        resolvePersonalVoicePlace(clean)?.let { return it }
        val center = userLatLng ?: viewport.first
        val span = (viewport.second ?: 25_000.0).coerceIn(10_000.0, 80_000.0)
        val source = if (settings.noGoogle) SearchSource.OSM else settings.searchSource
        val found = withContext(Dispatchers.IO) {
            val google = if (source != SearchSource.OSM) runCatching {
                GoogleClient.shared.quickSearch(clean, center, span)
            }.getOrDefault(emptyList()) else emptyList()
            val osm = if (source != SearchSource.GOOGLE && google.isEmpty()) runCatching {
                OpenPlaceSearch.search(clean, center, span)
            }.getOrDefault(emptyList()) else emptyList()
            (google + osm).filter { it.location.isWebMercatorCoordinate() }
        }
        return found.firstOrNull()
    }

    /** Shows and focuses a single place cleanly on the live map for Voice AI (preserving active navigation when guiding). */
    suspend fun voiceShowPlace(query: String): Place? {
        val place = voiceResolvePlace(query) ?: return null
        tab = AppTab.MAP
        val activeNav = nav
        if (activeNav != null && !activeNav.arrived) {
            activeNav.following = false
            navigationPlace = place
            showSpot(place.location)
        } else {
            select(place, focus = true)
        }
        return place
    }

    /** Closes any in-navigation place/stop preview, unpauses if paused, and snaps camera back to active navigation. */
    fun voiceResumeNavigation(): Boolean {
        val activeNav = nav ?: return false
        navigationPlace = null
        navStopPreview = null
        if (activeNav.paused) toggleNavigationPause()
        recenterNav()
        return true
    }

    /** True when Voice AI is minimized into its floating orb so maps, place cards, and stop lists stay unobstructed. */
    var voiceAssistantCompact by mutableStateOf(false)
    var stopPanelRequest by mutableStateOf<Pair<Int, String>?>(null)
    var stopListScrollRequest by mutableStateOf<Pair<Int, String>?>(null)
    var browseListScrollRequest by mutableStateOf<Pair<Int, String>?>(null)
    private var voiceUiReq = 0

    private fun focusPlaceSmooth(at: LatLng, zoom: Double = 16.0) {
        val m = map ?: return
        val current = visibleCamera?.invoke() ?: m.cameraPosition
        val targetZoom = maxOf(current.zoom, zoom).coerceAtMost(17.5)
        MapCam.animate(
            m,
            CameraPosition.Builder().target(at.ml()).zoom(targetZoom).tilt(0.0).bearing(current.bearing).build(),
            ms = if (settings.reducedMotion) 0 else 520,
            native = nativeCamera,
        )
    }

    /** Expands the active search/stop results list to full screen on Voice AI command. */
    fun voiceShowFullList(): Boolean {
        if (stopSearch != null) {
            stopPanelRequest = ++voiceUiReq to "FULL"
            return true
        }
        if (results.isNotEmpty() && nav == null) {
            detent = SheetDetent.FULL
            return true
        }
        return false
    }

    /** Collapses full list back to map overview so all pins are visible. */
    fun voiceShowMapOverview(): Boolean {
        if (stopSearch != null) {
            stopPanelRequest = ++voiceUiReq to "MAP"
            showStopOverview()
            return true
        }
        if (results.isNotEmpty() || selected != null) {
            detent = SheetDetent.PEEK
            return true
        }
        return false
    }

    private fun matchResultQuery(places: List<Place>, query: String, index1Based: Int?): Int {
        if (places.isEmpty()) return -1
        if (index1Based != null && index1Based in 1..places.size) return index1Based - 1
        val folded = Place.fold(query).trim()
        if (folded.isEmpty()) return -1
        val tokens = folded.split(Regex("\\s+")).filter { it.length >= 2 }
        fun stem(tok: String): String = when {
            tok.length >= 5 && (tok.endsWith("ka") || tok.endsWith("ku") || tok.endsWith("ky") || tok.endsWith("ce")) -> tok.dropLast(2)
            tok.length >= 5 && (tok.endsWith("a") || tok.endsWith("u") || tok.endsWith("y") || tok.endsWith("e")) -> tok.dropLast(1)
            else -> tok
        }
        val stems = tokens.map(::stem)
        places.indexOfFirst { Place.fold(it.name).contains(folded) }.takeIf { it >= 0 }?.let { return it }
        places.indexOfFirst { p ->
            val name = Place.fold(p.name)
            stems.any { s -> s.length >= 3 && name.contains(s) }
        }.takeIf { it >= 0 }?.let { return it }
        places.indexOfFirst { p ->
            val cat = Place.fold(p.category.orEmpty())
            stems.any { s -> s.length >= 3 && cat.contains(s) }
        }.takeIf { it >= 0 }?.let { return it }
        return -1
    }

    /** Smoothly scrolls the active list to a matched result, highlights its pin, and zooms the camera onto it. */
    fun voiceFocusResult(query: String, index1Based: Int? = null): Place? {
        val search = stopSearch
        if (search != null && search.visibleResults.isNotEmpty()) {
            val idx = matchResultQuery(search.visibleResults.map { it.place }, query, index1Based)
            if (idx !in search.visibleResults.indices) return null
            val candidate = search.visibleResults[idx]
            stopListScrollRequest = ++voiceUiReq to candidate.place.id
            showStopPin(candidate)
            stopPanelRequest = ++voiceUiReq to "MAP"
            focusPlaceSmooth(candidate.place.location, zoom = 16.0)
            return candidate.place
        }
        val list = visibleResults
        if (list.isNotEmpty()) {
            val idx = matchResultQuery(list, query, index1Based)
            if (idx !in list.indices) return null
            val place = list[idx]
            browseListScrollRequest = ++voiceUiReq to place.id
            select(place, focus = false)
            focusPlaceSmooth(place.location, zoom = 16.2)
            return place
        }
        return null
    }

    /** Opens Street View for [query], or the currently selected/previewed place, or the user's current position. */
    suspend fun voiceOpenStreetView(query: String?): String? {
        val clean = query?.trim().orEmpty()
        val place = when {
            clean.isNotEmpty() -> voiceResolvePlace(clean)
            else -> navigationPlace ?: selected
        }
        val targetCoord = place?.location ?: userLatLng ?: viewport.first
        val label = place?.name ?: kt("your current location", "tvé aktuální polohy")
        val pano = findNearestStreetView(targetCoord) ?: return null
        tab = AppTab.MAP
        val look = if (pano.location.distanceTo(targetCoord) > 3.0) Geo.bearing(pano.location, targetCoord) else pano.heading
        openStreetView(StreetViewRequest(place?.name ?: kt("Street View", "Street View"), pano, look))
        if (place != null) openStreetViewPlace(place)
        return label
    }

    var voiceSuggestedAlternative by mutableStateOf<Route?>(null)
        private set

    data class VoiceRouteReport(
        val alertsAhead: List<Pair<WazeAlert, Double>>,
        val fasterAlternative: Route?,
        val minutesSaved: Int,
        val currentRemainingMinutes: Int,
    )

    /** Checks upcoming Waze alerts along the remaining route and looks for a faster alternative route. */
    suspend fun voiceCheckRouteAndAlternatives(): VoiceRouteReport? {
        val n = nav ?: return null
        val along = n.progress?.alongMeters ?: 0.0
        val remainingSec = n.progress?.remainingSeconds ?: n.route.durationSeconds
        val upcoming = n.routeWaze
            .filter { it.along > along + 80.0 && settings.shows(it.alert) }
            .sortedBy { it.along }
            .take(8)
            .map { it.alert to (it.along - along) }
        val from = userLatLng ?: n.progress?.snapped ?: n.route.polyline.firstOrNull()
        val to = n.destination.location
        val via = n.stops.map(Place::location)
        var bestAlt: Route? = null
        var savedMin = 0
        if (from != null) {
            val mode = n.route.mode
            val engine = n.engineOverride ?: settings.routeEngine(mode)
            val alts = runCatching {
                withContext(Dispatchers.IO) {
                    Directions.routes(
                        from, to, mode,
                        avoidHighways = if (mode == TravelMode.DRIVE) settings.avoidHighways else false,
                        avoidTolls = if (mode == TravelMode.DRIVE) settings.avoidTolls else false,
                        useGoogle = !settings.noGoogle,
                        via = via,
                        alternatives = true,
                        mapboxToken = settings.activeMapboxToken,
                        engine = engine,
                    ).routes
                }
            }.getOrDefault(emptyList())
            val fastest = alts.minByOrNull { it.durationSeconds }
            if (fastest != null) {
                val diffMin = kotlin.math.round((remainingSec - fastest.durationSeconds) / 60.0).toInt()
                if (diffMin >= 2) {
                    bestAlt = fastest
                    savedMin = diffMin
                }
            }
        }
        voiceSuggestedAlternative = bestAlt
        return VoiceRouteReport(
            alertsAhead = upcoming,
            fasterAlternative = bestAlt,
            minutesSaved = savedMin,
            currentRemainingMinutes = kotlin.math.ceil(remainingSec / 60.0).toInt(),
        )
    }

    /** Switches active navigation to the previously suggested faster alternative route. */
    fun voiceSwitchSuggestedAlternative(): Route? {
        val alt = voiceSuggestedAlternative ?: return null
        voiceSuggestedAlternative = null
        switchNavRoute(alt)
        return alt
    }

    data class VoiceWeatherReport(
        val label: String,
        val isRoute: Boolean,
        val offsetMinutes: Int,
        val forecasts: List<RouteWeather.Forecast>,
    )

    /** Checks weather along the active/planned route OR at a named place/current location for [offsetMinutes] from now. */
    suspend fun voiceCheckWeather(query: String?, offsetMinutes: Int): VoiceWeatherReport? {
        val clean = query?.trim().orEmpty()
        val departure = System.currentTimeMillis() + offsetMinutes.coerceIn(0, 10_080) * 60_000L
        val activeRoute = if (clean.isEmpty()) (nav?.route ?: directions?.route) else null
        if (activeRoute != null) {
            val forecasts = withContext(Dispatchers.IO) {
                runCatching { RouteWeather.forecast(activeRoute, departure) }.getOrNull()
            }?.takeIf { it.isNotEmpty() } ?: return null
            val destName = nav?.destination?.name ?: directions?.destination?.name ?: kt("the route", "trase")
            return VoiceWeatherReport(destName, isRoute = true, offsetMinutes = offsetMinutes, forecasts = forecasts)
        }
        val targetPlace = if (clean.isNotEmpty()) voiceResolvePlace(clean) else (navigationPlace ?: selected)
        val at = targetPlace?.location ?: userLatLng ?: viewport.first
        val label = targetPlace?.name ?: kt("your area", "tvém okolí")
        val point = withContext(Dispatchers.IO) {
            runCatching { RouteWeather.pointForecast(at, departure) }.getOrNull()
        } ?: return null
        return VoiceWeatherReport(label, isRoute = false, offsetMinutes = offsetMinutes, forecasts = listOf(point))
    }

    var lastVoiceTransitTrip by mutableStateOf<TransitTrip?>(null)

    data class VoiceTransitReport(
        val mode: String,
        val targetName: String? = null,
        val target: Place? = null,
        val departures: List<Transitous.Departure> = emptyList(),
        val trip: TransitTrip? = null,
        val alternatives: List<TransitTrip> = emptyList(),
        val walkMetersToStop: Double? = null,
        val walkSecondsToStop: Double? = null,
        val boardingStopName: String? = null,
        val boardingStopLocation: LatLng? = null,
        val boardingPlatform: String? = null,
        val line: String? = null,
        val vehicle: String? = null,
        val headsign: String? = null,
        val departureMillis: Long? = null,
        val delayMinutes: Int? = null,
        val oppositeDirectionNearby: Boolean = false,
        val compassHint: String? = null,
        val rescueOptions: List<MapAssistant.TransitRescueOption> = emptyList(),
    )

    private fun compassDirectionLabel(from: LatLng, to: LatLng): String {
        val bearing = ((Geo.bearing(from, to) % 360.0) + 360.0) % 360.0
        val idx = (((bearing + 22.5) / 45.0).toInt()) % 8
        return if (czechUi) {
            listOf("na sever", "na severovýchod", "na východ", "na jihovýchod", "na jih", "na jihozápad", "na západ", "na severozápad")[idx]
        } else {
            listOf("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest")[idx]
        }
    }

    /**
     * Checks live nearby MHD departures, plans a transit route, finds the nearest boarding stop,
     * or executes a missed-connection rescue ("ujela mi tramvaj → jak se dostanu na nádraží?")
     * directly against TransitRouter (Oběhy + Transitous BOTH) from the user's live GPS.
     */
    suspend fun voiceCheckTransit(mode: String, query: String?): VoiceTransitReport? {
        val here = userLatLng ?: viewport.first
        val normalized = mode.lowercase(java.util.Locale.ROOT)
        if (normalized == "departures" || (normalized.isEmpty() && query.isNullOrBlank())) {
            val deps = withContext(Dispatchers.IO) {
                TransitRouter.nearbyDepartures(here, radiusMeters = 900, CzechTransitSource.BOTH)
            } ?: return null
            return VoiceTransitReport("departures", departures = deps.take(5))
        }
        val target = query?.takeIf(String::isNotBlank)?.let { voiceResolvePlace(it) }
            ?: transitGuidance?.destination
            ?: directions?.destination
            ?: nav?.destination
            ?: selected
            ?: return null

        val now = System.currentTimeMillis()
        // Query TransitRouter with BOTH (Oběhy + Transitous) directly from live GPS, with Google fallback if allowed.
        val page = withContext(Dispatchers.IO) {
            val motis = TransitRouter.planMotisChain(
                here, target.location, timeMillis = now, arriveBy = false,
                options = TransitOptions(), preferred = CzechTransitSource.BOTH,
                noGoogle = settings.noGoogle, cursor = null,
            )
            if (motis.trips.isNotEmpty()) motis
            else planTransitWithFallback(here, target.location, now, false, TransitOptions())
        }
        val rawTrips = page.trips.filter { it.rides.isNotEmpty() }
        // Filter out rides that already left or are impossible to reach on foot (critical for "ujela mi tramvaj"!)
        val catchableTrips = rawTrips.filter { trip ->
            val firstRide = trip.rides.firstOrNull() ?: return@filter false
            val boardAt = firstRide.calls.firstOrNull()?.at ?: firstRide.path.firstOrNull()
            val walkSec = trip.legs.firstOrNull()?.takeIf { it.isWalk }?.durationSeconds
                ?: boardAt?.let { here.distanceTo(it) / 1.35 } ?: 0.0
            val dep = firstRide.depart ?: return@filter true
            dep >= now + ((walkSec - 25.0).coerceAtLeast(20.0) * 1000.0).toLong()
        }.ifEmpty { rawTrips }

        val bestTrip = catchableTrips.firstOrNull()
        if (bestTrip != null) lastVoiceTransitTrip = bestTrip
        val firstRide = bestTrip?.rides?.firstOrNull()
        val boardCall = firstRide?.calls?.firstOrNull()
        val stopAt = boardCall?.at ?: firstRide?.path?.firstOrNull()
        val firstWalkLeg = bestTrip?.legs?.firstOrNull()?.takeIf { it.isWalk }
        val walkMeters = firstWalkLeg?.distanceMeters?.takeIf { it > 0.0 } ?: stopAt?.distanceTo(here)
        val walkSeconds = firstWalkLeg?.durationSeconds?.takeIf { it > 0.0 } ?: walkMeters?.let { it / 1.35 }

        // Enrich platform, real-time delay, and opposite-direction stop check from TransitRouter (Oběhy + Transitous).
        var platform = boardCall?.platform?.takeIf(String::isNotBlank)
        var liveDelay = firstRide?.delayMinutes
        var liveDepart = firstRide?.depart
        var oppositeNearby = false
        if (stopAt != null && firstRide != null) {
            withContext(Dispatchers.IO) {
                val stopPlace = Place(
                    id = boardCall?.stopId ?: "transit-stop:${firstRide.fromName}",
                    name = firstRide.fromName.ifBlank { boardCall?.name ?: target.name },
                    location = stopAt,
                    source = bestTrip.provider.wire,
                    category = kt("Transit stop", "Zastávka MHD"),
                )
                if (platform == null || liveDelay == null) {
                    val board = runCatching {
                        TransitRouter.board(stopPlace, CzechTransitSource.BOTH, at = null, arrivals = false, grouped = false)
                    }.getOrNull()
                    val rideDepart = firstRide.depart
                    val rideHeadsign = firstRide.headsign
                    val matchedDep = board?.departures?.firstOrNull { dep ->
                        dep.line.equals(firstRide.line, ignoreCase = true) &&
                            (rideHeadsign.isNullOrBlank() || Place.fold(dep.headsign).contains(Place.fold(rideHeadsign).take(6))) &&
                            (rideDepart == null || kotlin.math.abs(dep.time - rideDepart) <= 8 * 60_000L)
                    }
                    if (matchedDep != null) {
                        if (platform == null) platform = matchedDep.platform?.takeIf(String::isNotBlank)
                        if (liveDelay == null) liveDelay = matchedDep.delayMinutes
                        liveDepart = matchedDep.time
                    }
                }
                val delta = 0.0014 // ~150m box around boarding stop
                val nearbyStops = runCatching {
                    TransitRouter.mapStops(
                        Box(stopAt.lat - delta, stopAt.lng - delta * 1.6, stopAt.lat + delta, stopAt.lng + delta * 1.6),
                        stopAt, CzechTransitSource.BOTH, grouped = false,
                    )
                }.getOrNull().orEmpty()
                val foldedName = Place.fold(firstRide.fromName)
                oppositeNearby = nearbyStops.count { s ->
                    Place.fold(s.name) == foldedName && s.at.distanceTo(stopAt) in 8.0..140.0
                } >= 1
            }
        }

        val compass = stopAt?.let { compassDirectionLabel(here, it) }
        val rescueOptions = catchableTrips.take(3).mapIndexedNotNull { idx, trip ->
            val r = trip.rides.firstOrNull() ?: return@mapIndexedNotNull null
            val bc = r.calls.firstOrNull()
            val at = bc?.at ?: r.path.firstOrNull()
            val wLeg = trip.legs.firstOrNull()?.takeIf { it.isWalk }
            val wm = (wLeg?.distanceMeters?.takeIf { it > 0.0 } ?: at?.distanceTo(here) ?: 0.0).toInt()
            val ws = wLeg?.durationSeconds?.takeIf { it > 0.0 } ?: (wm / 1.35)
            val depMs = if (idx == 0) (liveDepart ?: r.depart) else r.depart
            val minsUntil = depMs?.let { kotlin.math.max(0, kotlin.math.ceil((it - now) / 60_000.0).toInt()) } ?: 0
            val clock = depMs?.let { Fmt.time(java.util.Date(it)) }.orEmpty()
            MapAssistant.TransitRescueOption(
                line = r.line,
                vehicle = r.mode.lowercase(java.util.Locale.ROOT),
                stopName = r.fromName.ifBlank { bc?.name.orEmpty() },
                platform = if (idx == 0) platform ?: bc?.platform?.takeIf(String::isNotBlank) else bc?.platform?.takeIf(String::isNotBlank),
                headsign = r.headsign?.takeIf(String::isNotBlank),
                minutesUntilDeparture = minsUntil,
                departureClock = clock,
                walkMeters = wm,
                walkMinutes = kotlin.math.max(1, kotlin.math.ceil(ws / 60.0).toInt()),
                delayMinutes = if (idx == 0) liveDelay else r.delayMinutes,
                totalMinutes = kotlin.math.max(1, kotlin.math.ceil(trip.durationSeconds / 60.0).toInt()),
                transfers = trip.transfers,
                oppositeDirectionNearby = if (idx == 0) oppositeNearby else false,
                compassHint = at?.let { compassDirectionLabel(here, it) },
            )
        }

        val report = VoiceTransitReport(
            mode = if (normalized == "nearest_stop_to") "nearest_stop_to" else if (normalized == "rescue") "rescue" else "route",
            targetName = target.name,
            target = target,
            trip = bestTrip,
            alternatives = catchableTrips.drop(1).take(3),
            walkMetersToStop = walkMeters,
            walkSecondsToStop = walkSeconds,
            boardingStopName = firstRide?.fromName?.ifBlank { boardCall?.name },
            boardingStopLocation = stopAt,
            boardingPlatform = platform,
            line = firstRide?.line,
            vehicle = firstRide?.mode,
            headsign = firstRide?.headsign,
            departureMillis = liveDepart ?: firstRide?.depart,
            delayMinutes = liveDelay,
            oppositeDirectionNearby = oppositeNearby,
            compassHint = compass,
            rescueOptions = rescueOptions,
        )

        if (normalized == "nearest_stop_to" || normalized == "rescue") {
            if (stopAt != null && firstRide != null) {
                val stopPlace = Place(
                    id = boardCall?.stopId ?: "transit-stop:${firstRide.fromName}",
                    name = firstRide.fromName.ifBlank { boardCall?.name ?: target.name },
                    location = stopAt,
                    source = bestTrip.provider.wire,
                    category = kt("Transit stop", "Zastávka MHD"),
                )
                tab = AppTab.MAP
                if (normalized == "rescue") {
                    // Preview the rescue route on the map without hiding the 1-tap rescue card in VoiceAssistantOverlay
                    directions = DirectionsState(
                        destination = target,
                        mode = TravelMode.WALK,
                        transit = true,
                        trips = catchableTrips,
                        trip = 0,
                        transitSource = bestTrip.provider.wire,
                    )
                    frame(listOf(here, stopAt, target.location), bottomFraction = 0.42f, top = 120, flat = true)
                } else {
                    showTransitStop(stopPlace)
                    showSpot(stopAt)
                }
            }
            return report
        }
        tab = AppTab.MAP
        if (isGuiding) endNavigation()
        openDirections(target, startNow = false)
        showTransit()
        return report
    }

    /** Finds the cheapest fuel station along the route (or nearby if browsing) and selects it on the map. */
    suspend fun voiceFindCheapestFuel(): Pair<Place, String?>? {
        val center = userLatLng ?: viewport.first
        val candidates = withContext(Dispatchers.IO) {
            val google = if (!settings.noGoogle) runCatching {
                GoogleClient.shared.quickSearch(kt("gas station", "čerpací stanice"), center, 18_000.0)
            }.getOrDefault(emptyList()) else emptyList()
            google.filter { FuelPrices.isStation(it) && it.location.isWebMercatorCoordinate() }
        }
        if (candidates.isEmpty()) return null
        val quotes: Map<String, FuelPrices.Quote> = withContext(Dispatchers.IO) {
            runCatching { FuelPrices.quotes(candidates.take(15)) }.getOrDefault(emptyMap())
        }
        val best = candidates.minByOrNull { place ->
            FuelPrices.cheapestPrice(quotes[place.id], place.fuelPrice) ?: Double.MAX_VALUE
        } ?: candidates.first()
        val priceLabel = quotes[best.id]?.labels?.firstOrNull() ?: best.fuelPrice
        if (nav != null && !nav!!.arrived) {
            nav!!.following = false
            navigationPlace = best
            showSpot(best.location)
        } else {
            tab = AppTab.MAP
            select(best, focus = true)
        }
        return best to priceLabel
    }

    /** Saves current GPS position as the user's parked car shortcut. */
    fun voiceSaveParking(): Boolean {
        val here = userLatLng ?: return false
        settings.parking = Place(
            id = "parking-${System.currentTimeMillis()}",
            name = kt("Parked car", "Zaparkované auto"),
            location = here,
            source = "shortcut",
            category = kt("Parking", "Parkování"),
        )
        return true
    }

    /** Saves the currently shown place (or named place) to favorites. */
    suspend fun voiceSavePlace(query: String?): Place? {
        val clean = query?.trim().orEmpty()
        val target = if (clean.isNotEmpty()) voiceResolvePlace(clean) else (navigationPlace ?: selected)
        target ?: return null
        if (settings.saved.none { it.id == target.id }) {
            settings.saved = listOf(target) + settings.saved
        }
        return target
    }

    /** Applies a quick hands-free navigation/map toggle command. */
    fun voiceApplyControl(cmd: String): Boolean = when (cmd) {
        "mute" -> {
            nav?.voiceMode = VoiceMode.OFF
            settings.voice = false
            true
        }
        "unmute" -> {
            nav?.voiceMode = VoiceMode.ALL
            settings.voice = true
            true
        }
        "night_on" -> {
            settings.mapStyleMode = MapStyleMode.DARK
            true
        }
        "night_off" -> {
            settings.mapStyleMode = MapStyleMode.LIGHT
            true
        }
        "overview" -> {
            val activeNav = nav ?: return false
            activeNav.following = false
            navOverview = true
            frame(activeNav.route.polyline, bottomFraction = 0.16f, top = 88, flat = true)
            true
        }
        "avoid_tolls" -> {
            settings.avoidTolls = true
            true
        }
        "allow_tolls" -> {
            settings.avoidTolls = false
            true
        }
        "avoid_highways" -> {
            settings.avoidHighways = true
            true
        }
        "allow_highways" -> {
            settings.avoidHighways = false
            true
        }
        else -> false
    }

    /** Resolves a voice navigation target without starting turn-by-turn guidance yet (so confirmation TTS finishes cleanly). */
    suspend fun voiceResolveNavigationTarget(query: String?): Place? {
        val clean = query?.trim().orEmpty()
        return when {
            clean.isEmpty() -> selected ?: directions?.destination
            selected != null && Place.fold(selected!!.name).contains(Place.fold(clean)) -> selected
            else -> voiceResolvePlace(clean) ?: selected
        }
    }

    /** Starts turn-by-turn navigation to an already-resolved [place]. */
    fun voiceLaunchNavigation(
        place: Place,
        travelMode: TravelMode? = null,
        engine: RouteEngine? = null,
        avoidTolls: Boolean? = null,
        avoidHighways: Boolean? = null,
    ) {
        val mode = travelMode ?: directions?.mode ?: settings.defaultMode
        if (isGuiding) endNavigation()
        outingSheetOpen = false
        openDirections(
            place,
            mode = mode,
            startNow = true,
            engineOverride = engine,
            avoidTollsOverride = avoidTolls,
            avoidHighwaysOverride = avoidHighways,
        )
    }

    /** Autonomously resolves destination (or uses currently shown place) and starts turn-by-turn navigation. */
    suspend fun voiceStartNavigation(
        query: String?,
        travelMode: TravelMode? = null,
        engine: RouteEngine? = null,
        avoidTolls: Boolean? = null,
        avoidHighways: Boolean? = null,
    ): Place? {
        val place = voiceResolveNavigationTarget(query) ?: return null
        voiceLaunchNavigation(place, travelMode, engine, avoidTolls, avoidHighways)
        return place
    }

    /** Autonomously resolves destination (or uses currently shown place) and opens pre-route preview. */
    suspend fun voicePlanRoute(
        query: String?,
        travelMode: TravelMode? = null,
        engine: RouteEngine? = null,
    ): Place? {
        val clean = query?.trim().orEmpty()
        val place = if (clean.isEmpty()) selected else voiceResolvePlace(clean) ?: selected
        place ?: return null
        val mode = travelMode ?: settings.defaultMode
        if (isGuiding) endNavigation()
        outingSheetOpen = false
        openDirections(place, mode = mode, startNow = false, engineOverride = engine)
        return place
    }

    /** Resolves and validates a stop that can be added to the active route without mutating navigation yet. */
    suspend fun voiceResolveAddableStop(query: String): Place? {
        val n = nav ?: return null
        val place = voiceResolvePlace(query) ?: return null
        return place.takeIf {
            !n.rerouting && n.stops.size < 8 && n.stops.none(it::matchesNearby) && !n.destination.matchesNearby(it)
        }
    }

    /** Commits a previously validated stop to active navigation after Voice AI speech completes. */
    fun voiceCommitAddStop(place: Place): Boolean {
        val n = nav ?: return false
        if (n.rerouting || n.stops.size >= 8 || n.stops.any(place::matchesNearby) || n.destination.matchesNearby(place)) {
            return false
        }
        n.addStop(place)
        return true
    }

    /** Autonomously adds a named stop along the active navigation route. */
    suspend fun voiceAddStop(query: String): Place? {
        val place = voiceResolveAddableStop(query) ?: return null
        return place.takeIf { voiceCommitAddStop(it) }
    }

    private var stopDraftJob: Job? = null
    var stopDraft by mutableStateOf<StopSearch?>(null)
        private set

    fun clearStopDraft() {
        stopDraftJob?.cancel()
        stopDraftJob = null
        stopDraft = null
    }

    private val highwayDirectRegex = Regex("""\b(?:primo\s+na\s+dalnici|na\s+dalnici|bez\s+sjezdu|odpociv\w*|on\s+(?:the\s+)?(?:highway|motorway|freeway)|motorway\s+services?)\b""")

    fun searchStops(query: String, named: Boolean = false, parking: Boolean = false, draft: Boolean = false,
                    maxDetour: Int? = null, onHighwayOnly: Boolean = false) =
        searchStopsInternal(query, named, parking, draft, maxDetour, onHighwayOnly = onHighwayOnly)

    internal fun askAlongRoute(query: String, maxDetour: Int?, session: AssistantSession, onHighwayOnly: Boolean = false) =
        searchStopsInternal(query, named = false, parking = false, draft = false, maxDetour, session, onHighwayOnly)

    private fun searchStopsInternal(
        query: String, named: Boolean, parking: Boolean, draft: Boolean, maxDetour: Int?,
        assistant: AssistantSession? = null, onHighwayOnly: Boolean = false,
    ) {
        if (!draft) navigationPlace = null
        val q = query.trim()
        if (q.isEmpty()) return
        val wantHighwayOnly = onHighwayOnly || highwayDirectRegex.containsMatchIn(Place.fold(q))
        if (!draft && !parking && assistant == null) settings.addRecentStopSearch(q)
        val driving = nav
        val d = directions
        val route = driving?.route ?: d?.route
        val endpoints = d?.endpoints(userLatLng)
        val origin = endpoints?.first ?: userLatLng ?: viewport.first
        val line = route?.polyline?.takeIf { it.size >= 2 } ?: listOf(origin, endpoints?.second ?: origin)
        val cum = Geo.cumulative(line)
        val start = (driving?.progress?.alongMeters ?: 0.0).coerceIn(0.0, cum.last())
        val end = if (driving == null) cum.last() else min(cum.last(), start + 42_000.0)
        val span = end - start
        val existing = driving?.stops ?: d?.stops.orEmpty()
        val destinationId = (driving?.destination ?: d?.orderedPlaces()?.lastOrNull())?.id
        val useGoogle = settings.welcomed && !settings.noGoogle
        val language = settings.language.locale.toLanguageTag()
        val fuelQuery = OutdoorData.kind(q) == "fuel" || FuelPrices.isFuelRequest(q)
        val wantSameSide = wantHighwayOnly
        val search = StopSearch(q, wasFollowing = stopSearch?.wasFollowing ?: (driving?.following == true),
            parking = parking, maxDetour = maxDetour, assistantSessionId = assistant?.id,
            onHighwayOnly = wantHighwayOnly, sameSideOnly = wantSameSide)
        clearStopDraft()
        if (draft) {
            stopDraft = search
        } else {
            stopSearchJob?.cancel()
            stopSearch = search
            addingStop = false
            if (driving == null) map?.cancelTransitions()
        }
        val job = scope.launch {
            try {
                val quick = MapAssistant.quickQuery(q, language)
                val fuel = OutdoorData.kind(q) == "fuel" || FuelPrices.isFuelRequest(q)
                val intent = quick ?: assistant?.run { MapAssistant.parse(it, q, language) }
                val terms = (intent?.terms ?: listOf(q)).let { if (fuel) it.take(1) else it }
                val limit = listOfNotNull(intent?.maxMinutes, MapAssistant.explicitLimit(q), maxDetour).minOrNull()
                val results = withContext(Dispatchers.Default) {
                    if (parking && driving != null) {
                        val target = driving.destination.location
                        val places = coroutineScope {
                            val osm = async {
                                val nearby = ArrivalHelp.parking(target)?.map { park ->
                                    Place("osm:parking:${park.id}", park.name ?: "Parking", park.location, "osm",
                                        category = "Parking", address = listOfNotNull(park.kind,
                                            park.fee?.let { if (it) "Paid parking" else "Free parking" },
                                            park.spaces?.let { "$it spaces" }).joinToString(" · ").ifBlank { null })
                                }.orEmpty()
                                nearby.ifEmpty { OutdoorData.find(OutdoorData.PARKING, target, 1400.0).orEmpty() }
                            }
                            val google = async { if (useGoogle) PlaceSearch.namedNearby("parking", target, 2800.0, true) else emptyList() }
                            OutdoorData.combine(google.await(), osm.await())
                        }
                        return@withContext places.map { StopCandidate(it, null, target.distanceTo(it.location)) }
                            .filter { it.offset <= 1500 && it.place.id != destinationId }.sortedBy { it.offset }.take(20)
                    }
                    val biased = assistant != null || limit != null
                    val count = ceil(span / (if (driving == null) 27_000 else 14_000)).toInt()
                        .coerceIn(1, if (draft || driving != null) 3 else if (biased) 12 else 72)
                    val window = Geo.slice(line, start, end, cum)
                    val windowCum = Geo.cumulative(window)
                    val probes = (0 until count).flatMap { i -> terms.map { term -> i to term } }
                    val found = probes.chunked(4).flatMap { batch ->
                        coroutineScope {
                            batch.map { (i, term) ->
                                async {
                                    val center = if (span > 0) Geo.point(line, start + span * (i + 0.5) / count, cum) else origin
                                    val width = max(4_000.0, span / count * 1.65)
                                    if (named) PlaceSearch.namedNearby(term, center, width, useGoogle)
                                    else PlaceSearch.search(term, center, width, useGoogle,
                                        pages = if (driving != null || draft) 1 else 3).places
                                }
                            }.awaitAll().flatten()
                        }
                    }
                    val sourcePlaces = if (fuel) FuelPrices.rankedStations(found.filter(FuelPrices::isStation), origin) else found
                    val candidates = sourcePlaces.mapNotNull { p ->
                        if (intent?.matches(p) == false) return@mapNotNull null
                        if (p.id == destinationId || existing.any(p::matchesNearby)) return@mapNotNull null
                        if (span <= 1 || window.size < 2) {
                            val distance = origin.distanceTo(p.location)
                            return@mapNotNull if (distance < 3500) StopCandidate(p, null, distance) else null
                        }
                        val at = Geo.project(p.location, window, windowCum)
                        val corridor = if (named) 5_000.0 else 2_200.0
                        if (at.offset > corridor || (driving != null && at.along < 30 && !named)) return@mapNotNull null
                        val routePos = start + at.along
                        val sameSide = Geo.isSameSide(p.location, at.side)
                        val speedAt = route?.speedLimits?.lastOrNull { it.startMeters <= routePos }
                        val fastRoad = speedAt?.unrestricted == true || (speedAt?.kmh ?: 0.0) >= 105.0
                        val nameFolded = Place.fold("${p.name} ${p.address.orEmpty()} ${p.category.orEmpty()}")
                        val restAreaHint = "odpociv" in nameFolded || "d1" in nameFolded || "d2" in nameFolded ||
                            "d5" in nameFolded || "d8" in nameFolded || "d11" in nameFolded || "d35" in nameFolded ||
                            "d46" in nameFolded || "motorway" in nameFolded || "autobahn" in nameFolded || "services" in nameFolded
                        val onHighway = sameSide && (at.offset <= 220.0 || (at.offset <= 360.0 && (fastRoad || restAreaHint)))
                        StopCandidate(p, at.along, at.offset, routePos, sameSide = sameSide, onHighway = onHighway)
                    }
                    val ranked = if (driving != null || span <= 42_000) candidates.sortedBy { (it.ahead ?: 0.0) + it.offset * 3 }
                        else {
                            val bands = candidates.groupBy { ((it.ahead ?: 0.0) / (span / 30).coerceAtLeast(28_000.0)).toInt() }
                            bands.values.flatMap { group -> group.sortedBy { it.offset }.take(3) }.sortedBy { it.ahead }
                        }
                    buildList<StopCandidate> {
                        for (p in ranked) {
                            if (fuel || none { it.place.sameResult(p.place) }) add(p)
                            if (size == 100) break
                        }
                    }
                }
                if (draft) {
                    if (stopDraft === search && addingStop) stopDraft = search.copy(loading = false, results = results.take(14))
                    return@launch
                }
                if (stopSearch !== search) return@launch
                if (nav !== driving || directions?.destination?.id != d?.destination?.id) {
                    closeStopSearch(restore = false)
                    return@launch
                }
                if (driving != null && driving.route.id != route?.id) {
                    searchStopsInternal(q, named, parking, draft = false, maxDetour, assistant)
                    return@launch
                }
                val isFuel = !parking && (FuelPrices.isFuelRequest(q) ||
                    (results.isNotEmpty() && results.count { FuelPrices.isStation(it.place) } >= max(1, results.size / 2)))
                val needTimes = limit != null || isFuel
                suspend fun estimateTimes(): Map<String, Double> {
                    if (parking || route == null || span <= 0) return emptyMap()
                    val distance = when (route.mode) {
                        TravelMode.DRIVE -> 1_200.0
                        TravelMode.BIKE -> 450.0
                        TravelMode.WALK -> 180.0
                    }
                    val candidates = results.filter { it.routeMeters != null }.let {
                        if (needTimes) it.sortedBy(StopCandidate::offset).take(24) else it.take(8)
                    }
                    val entryMeters = candidates.map { max(start, requireNotNull(it.routeMeters) - distance) }
                    val exitMeters = candidates.map { min(end, requireNotNull(it.routeMeters) + distance) }
                    val entries = entryMeters.map { Geo.point(line, it, cum) }
                    val rejoin = exitMeters.map { Geo.point(line, it, cum) }
                    val bearings = entryMeters.map { m ->
                        val p1 = Geo.point(line, max(0.0, m - 25.0), cum)
                        val p2 = Geo.point(line, min(cum.last(), m + 25.0), cum)
                        if (p1.distanceTo(p2) > 2.0) Geo.bearing(p1, p2) else null
                    }
                    val detours = OSRM.detours(entries, candidates.map { it.place.location }, rejoin, route.mode, entryBearings = bearings)
                    return candidates.zip(detours.orEmpty()).mapNotNull { (candidate, seconds) ->
                        seconds?.let { candidate.place.id to it }
                    }.toMap()
                }
                val (times, initialFuelQuotes) = coroutineScope {
                    val timesJob = async {
                        if (needTimes || (assistant != null && !parking)) estimateTimes() else emptyMap()
                    }
                    val fuelJob = async {
                        if (!isFuel) emptyMap()
                        else withTimeoutOrNull(5_500) {
                            FuelPrices.quotes(results.map { it.place })
                        }.orEmpty()
                    }
                    timesJob.await() to fuelJob.await()
                }
                val enrichedResults = if (initialFuelQuotes.isEmpty()) results else results.map { candidate ->
                    val quote = initialFuelQuotes[candidate.place.id]
                    val liveLabel = quote?.labels?.joinToString(" · ")
                    if (liveLabel != null) candidate.copy(place = candidate.place.copy(fuelPrice = liveLabel)) else candidate
                }
                val refinedResults = enrichedResults.map { c ->
                    val detourSec = times[c.place.id]
                    val confirmedHighway = c.onHighway && (detourSec == null || detourSec <= 210.0)
                    c.copy(onHighway = confirmedHighway)
                }
                val eligible = refinedResults
                    .filter { limit == null || (times[it.place.id]?.let { seconds -> seconds <= limit * 60 } == true) }
                    .let { list ->
                        when {
                            isFuel -> {
                                val knownPrices = list.mapNotNull { FuelPrices.cheapestPrice(initialFuelQuotes[it.place.id], it.place.fuelPrice) }
                                val medianPrice = knownPrices.sorted().let { sorted ->
                                    if (sorted.isEmpty()) 36.0 else sorted[sorted.size / 2]
                                }
                                // Composite score (lower is better): real live price + detour penalty + highway/side bonus + closed penalty - rating bonus.
                                list.sortedWith(
                                    compareBy<StopCandidate> { c ->
                                        val price = FuelPrices.cheapestPrice(initialFuelQuotes[c.place.id], c.place.fuelPrice)
                                        val effectivePrice = price ?: (medianPrice + 2.8)
                                        val detourMin = (times[c.place.id] ?: (c.offset / 12.0)).coerceAtLeast(0.0) / 60.0
                                        val sidePenalty = if (!c.sameSide) 3.5 else 0.0
                                        val highwayBonus = if (c.onHighway) -1.6 else 0.0
                                        val closedPenalty = if (c.place.openNow == false) 8.0 else 0.0
                                        val ratingBonus = ((c.place.rating ?: 4.0) - 3.5).coerceIn(-1.0, 1.5) * 0.45
                                        effectivePrice + detourMin * 0.85 + sidePenalty + highwayBonus + closedPenalty - ratingBonus
                                    }.thenBy { times[it.place.id] ?: Double.MAX_VALUE }
                                )
                            }
                            limit != null -> list.sortedBy { candidate -> times[candidate.place.id] }
                            else -> list
                        }
                    }
                val toRank = if (assistant == null) eligible else eligible.take(18)
                val matches = if (assistant == null || toRank.isEmpty()) emptyList() else try {
                    withTimeoutOrNull(8_500) {
                        assistant.run { MapAssistant.rank(it, q, language, toRank.map(StopCandidate::place), times) }
                    }.orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
                val ordered = matches.map { toRank[it.index] } + eligible.filterNot { candidate ->
                    matches.any { candidate.place.id == toRank[it.index].place.id }
                }
                val reasons = matches.associate { toRank[it.index].place.id to it.reason }
                ensureActive()
                if (stopSearch !== search) return@launch
                if (nav !== driving || (nav?.route ?: directions?.route)?.id != route?.id) {
                    closeStopSearch(restore = false)
                    return@launch
                }
                val startWithMapAhead = driving != null && !parking && settings.stopSearchStartView == StopSearchStartView.MAP_AHEAD
                val finishedSearch = search.copy(
                    loading = false,
                    results = ordered,
                    selected = if (startWithMapAhead || (driving != null && settings.stopSearchStartView == StopSearchStartView.LIST_FIRST)) null
                        else ordered.firstOrNull().takeIf { route != null && !parking },
                    overview = startWithMapAhead,
                    detours = times,
                    fuelQuotes = initialFuelQuotes,
                    maxDetour = limit,
                    reasons = reasons,
                    detoursUnavailable = limit != null && results.isNotEmpty() && times.isEmpty(),
                )
                stopSearch = finishedSearch
                when {
                    startWithMapAhead -> showStopOverview()
                    driving == null -> finishedSearch.selected?.let(::showStopPin)
                }
                if (!parking && !isFuel) launch {
                    val prices = FuelPrices.quotes(ordered.map { it.place })
                    if (prices.isNotEmpty()) stopSearch?.takeIf { it.id == search.id }?.let {
                        stopSearch = it.copy(fuelQuotes = prices)
                    }
                }
                if (!needTimes && !parking) {
                    val estimates = estimateTimes()
                    ensureActive()
                    if (nav === driving && (nav?.route ?: directions?.route)?.id == route?.id) {
                        stopSearch?.takeIf { it.id == search.id }?.let { stopSearch = it.copy(detours = estimates) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (draft && stopDraft === search) {
                    stopDraft = search.copy(loading = false)
                } else if (assistant != null && stopSearch?.id == search.id) {
                    stopSearch = search.copy(loading = false, assistantFailed = true)
                } else if (stopSearch?.id == search.id) {
                    stopSearch = search.copy(loading = false, detoursUnavailable = maxDetour != null)
                }
            }
        }
        if (assistant != null) assistant.cancelWithSession(job)
        if (draft) stopDraftJob = job else stopSearchJob = job
    }

    fun selectStopPin(id: String) {
        val candidate = stopSearch?.visibleResults?.firstOrNull { it.place.id == id } ?: return
        showStopPin(candidate)
    }

    fun filterOpenStops(enabled: Boolean) {
        val search = stopSearch ?: return
        val filtered = search.copy(onlyOpen = enabled)
        stopSearch = filtered.copy(selected = search.selected?.takeIf { it in filtered.visibleResults })
    }

    fun filterHighwayStops(enabled: Boolean) {
        val search = stopSearch ?: return
        val filtered = search.copy(onHighwayOnly = enabled)
        stopSearch = filtered.copy(selected = search.selected?.takeIf { it in filtered.visibleResults })
    }

    fun filterSameSideStops(enabled: Boolean) {
        val search = stopSearch ?: return
        val filtered = search.copy(sameSideOnly = enabled)
        stopSearch = filtered.copy(selected = search.selected?.takeIf { it in filtered.visibleResults })
    }

    fun showStopPin(candidate: StopCandidate) {
        val search = stopSearch ?: return
        if (search.selected != candidate || search.overview) stopSearch = search.copy(selected = candidate, overview = false)
        nav?.following = false
        val zoom = MapCam.zoomFor(480.0, candidate.place.location.lat, mapWidthDp).coerceIn(15.2, 16.8)
        frame(listOf(candidate.place.location), bottomFraction = 0.30f, top = 165, flat = true,
            duration = if (settings.reducedMotion) 0 else 360, singlePointZoom = zoom)
    }

    fun returnFromStopPreview() {
        val search = stopSearch ?: return
        if (nav == null) return
        if (search.overview) stopSearch = search.copy(overview = false)
        recenterNav()
    }

    fun showStopOverview() {
        val search = stopSearch ?: return
        val visible = search.visibleResults
        if (visible.isEmpty()) return
        stopSearch = search.copy(overview = true, selected = null)
        nav?.following = false
        val driving = nav
        if (driving != null) {
            // Frame ONLY the car + the upcoming route corridor ahead + nearest 5 stops ahead so the driver always knows where they are!
            val car = driving.progress?.snapped ?: userLatLng
            val line = driving.route.polyline
            val cum = Geo.cumulative(line)
            val along = (driving.progress?.alongMeters ?: 0.0).coerceIn(0.0, cum.last())
            val nearestAhead = visible.sortedBy { it.ahead ?: Double.MAX_VALUE }.take(5)
            val maxAhead = (nearestAhead.maxOfOrNull { it.ahead ?: 0.0 } ?: 12_000.0).coerceIn(4_000.0, 28_000.0)
            val aheadSlice = if (line.size >= 2) Geo.slice(line, along, min(cum.last(), along + maxAhead + 1_500.0), cum) else emptyList()
            val focusPoints = buildList {
                car?.let(::add)
                addAll(nearestAhead.map { it.place.location })
                if (aheadSlice.isNotEmpty()) {
                    add(aheadSlice.first())
                    add(aheadSlice[aheadSlice.size / 2])
                    add(aheadSlice.last())
                }
            }
            frame(focusPoints, bottomFraction = 0.22f, top = 175, flat = true,
                duration = if (settings.reducedMotion) 0 else 480, singlePointZoom = 15.5)
        } else {
            val points = visible.map { it.place.location }
            frame(points, bottomFraction = if (search.selected == null) 0.17f else 0.34f,
                top = 135, flat = true, duration = if (settings.reducedMotion) 0 else 470, singlePointZoom = 16.5)
        }
    }

    fun showBrowseResultsOnMap() {
        val points = visibleResults.map { it.location }
        if (points.isEmpty()) return
        detent = SheetDetent.PEEK
        frame(points, bottomFraction = 0.18f, top = 140, flat = true,
            duration = if (settings.reducedMotion) 0 else 470, singlePointZoom = 16.5)
    }

    fun closeStopSearch(restore: Boolean = true) {
        val search = stopSearch ?: return
        stopSearchJob?.cancel()
        stopSearch = null
        if (restore) {
            if (search.wasFollowing && nav?.following == false) recenterNav()
            else if (nav == null) frameRoute()
        }
    }

    fun acceptStop(candidate: StopCandidate) {
        val driving = nav
        if (driving != null && stopSearch?.parking == true) {
            closeStopSearch()
            driving.parkAt(candidate.place)
            return
        }
        stopDraft?.query?.let(settings::addRecentStopSearch)
        settings.addRecentPlace(candidate.place)
        val route = driving?.route ?: directions?.route
        val existing = driving?.stops ?: directions?.orderedPlaces()?.drop(1)?.dropLast(1)?.filterNotNull().orEmpty()
        val along = candidate.routeMeters
        val cum = route?.let { Geo.cumulative(it.polyline) }
        val idx = if (along == null || route == null || cum == null) (if (driving != null) 0 else existing.size) else {
            existing.indexOfFirst { Geo.project(it.location, route.polyline, cum).along > along }
                .takeIf { it >= 0 } ?: existing.size
        }
        closeStopSearch(restore = driving != null)
        if (driving != null) driving.addStop(candidate.place, idx) else addStop(candidate.place, idx)
        addingStop = false
    }

    fun addStop(p: Place, index: Int = directions?.stops?.size ?: 0) {
        val d = directions ?: return
        if (d.stops.size >= 8) return
        val insertion = (if (d.reversed) d.stops.size - index else index).coerceIn(0, d.stops.size)
        edit { it.copy(stops = it.stops.toMutableList().apply { add(insertion, p) }, stopsOptimized = false) }
        reloadRoutes()
    }

    fun removeStop(i: Int) {
        val d = directions ?: return
        if (i !in d.stops.indices) return
        val index = if (d.reversed) d.stops.lastIndex - i else i
        edit { it.copy(stops = it.stops.filterIndexed { j, _ -> j != index }, stopsOptimized = false) }
        reloadRoutes()
    }

    fun optimizeStopOrder(): Boolean {
        val d = directions ?: return false
        if (d.transit || d.stops.size < 2) return false
        val (from, to) = d.endpoints(userLatLng)
        val origin = from ?: return false
        val dest = to ?: return false
        val current = if (d.reversed) d.stops.reversed() else d.stops
        val optimized = StopOptimizer.optimizeOrder(origin, current, dest)
        val updated = if (d.reversed) optimized.reversed() else optimized
        val changed = updated.map { it.id } != d.stops.map { it.id }
        edit { it.copy(stops = if (changed) updated else it.stops, stopsOptimized = true) }
        if (changed) reloadRoutes()
        return changed
    }

    /** 0 leave now, 1 depart at, 2 arrive by. */
    fun setRoadTime(kind: Int, atMillis: Long) {
        val d = directions ?: return
        edit {
            it.copy(
                roadTimeMillis = if (kind == 0) null else atMillis,
                roadArriveBy = kind == 2,
                routes = it.routes - TravelMode.DRIVE,
                selected = 0,
            )
        }
        loadPlan()
    }

    fun setTransitTime(kind: Int, atMillis: Long) {
        edit { it.copy(transitTime = if (kind == 0) null else atMillis, arriveBy = kind == 2, preferredTransitLines = emptyList()) }
        loadTransit()
    }

    fun setTransitOptions(options: TransitOptions) {
        if (directions?.transitOptions == options) return
        edit { it.copy(transitOptions = options, preferredTransitLines = emptyList()) }
        loadTransit()
    }

    fun showTransit() {
        stopRouteReplay(restore = false)
        val d = directions ?: return
        if (d.transit) return
        edit { it.copy(transit = true, startRequested = false, readyToStartRouteId = null) }
        val needsReload = d.trips.isNullOrEmpty() || d.transitTime == null && System.currentTimeMillis() - transitLoadedAt > 120_000
        if (needsReload) {
            loadTransit()
        } else {
            recommendTransitWalk(d.trips!!)
        }
        frameRoute()
    }

    private fun recommendTransitWalk(trips: List<TransitTrip>) {
        val d = directions?.takeIf { it.transit } ?: return
        val walking = d.routes[TravelMode.WALK]?.firstOrNull() ?: return
        if (Transitous.walkIsFaster(walking.durationSeconds, trips, d.transitTime ?: System.currentTimeMillis(), d.arriveBy)) {
            edit { it.copy(recommendedWalk = walking) }
        }
    }

    fun selectTrip(i: Int) {
        edit { it.copy(trip = i) }
        frameRoute()
        directions?.takeIf { it.transitSource == "google" }?.pickedTrip?.let(::shapeGoogleTransitTrip)
    }

    fun selectRoute(i: Int) {
        plannedStep = null
        edit { it.copy(selected = i) }
        mapTick++
    }

    fun reloadRoutes() {
        if (directions == null) return
        resetPlanRequests()
        transitShapeJob?.cancel()
        edit { it.copy(routes = emptyMap(), loading = emptySet(), errors = emptyMap(), selected = 0, readyToStartRouteId = null,
            trips = null, tripsError = null, trip = 0, transitEarlier = null, transitLater = null, transitQueryEndpoints = null,
            transitSource = null, transitPaging = false, walkingEntrance = null, drivingEntrance = null, useRawDestination = false,
            smartEntranceEnabled = false, smartEntranceSearching = false, smartEntranceNotFound = false,
            avoid = emptyList(), avoidNames = emptyList(), beforeAvoid = null) }
        loadPlan()
    }

    fun selectPlannerEngine(engine: RouteEngine) {
        val current = directions ?: return
        if (current.transit || current.engineOverride == engine) return
        edit { it.copy(engineOverride = engine) }
        reloadRoutes()
    }

    fun selectVehicleProfile(profile: VehicleProfile) {
        if (settings.vehicleProfile == profile) return
        settings.vehicleProfile = profile
        if (directions != null) reloadRoutes()
    }

    fun toggleVignette(code: String) {
        settings.ownedVignettes = if (code in settings.ownedVignettes) {
            settings.ownedVignettes - code
        } else {
            settings.ownedVignettes + code
        }
        if (directions != null) reloadRoutes()
    }

    /**
     * End the trip at [p] instead of the place picked (its main entrance, or a car park near it),
     * with [note] saying so; null goes back to the place itself.
     */
    fun endAt(p: LatLng?, note: String?) {
        val d = directions ?: return
        val place = d.original ?: d.destination
        if (p != null) {
            val dest = place.copy(location = p, name = if (note != null && note != "Main entrance") note else place.name)
            edit { it.copy(original = place, destination = dest, endNote = note) }
        } else {
            edit { it.copy(destination = place, original = null, endNote = null) }
        }
        reloadRoutes()
    }

    /** Start the trip from [p] instead of here; null goes back to your location. */
    fun setOrigin(p: Place?) {
        if (directions == null) return
        edit { it.copy(start = p, reversed = false, useCurrentOrigin = true) }
        reloadRoutes()
    }

    /** "Avoid Bassett Avenue?" after tapping the planned route. */
    var avoidAsk by mutableStateOf<AvoidAsk?>(null)
    var avoidBusy by mutableStateOf(false)
    private var avoidJob: Job? = null
    var pickingOrigin by mutableStateOf(false)
    var pickingDestination by mutableStateOf(false)
    var placingEndpoint by mutableStateOf<Boolean?>(null)
        private set

    fun beginEndpointPin(destination: Boolean) {
        if (directions == null) return
        pickingOrigin = false
        pickingDestination = false
        placingEndpoint = destination
    }

    fun finishEndpointPin(at: LatLng? = null) {
        val destination = placingEndpoint ?: return
        placingEndpoint = null
        if (directions == null) return
        if (at == null) {
            if (destination) pickingDestination = true else pickingOrigin = true
            return
        }
        val point = Place("pin:${at.lat},${at.lng}", "Dropped pin", at, "pin")
        if (destination) setDestination(point) else setOrigin(point)
    }

    fun positionEndpointPin(at: LatLng): Boolean {
        if (placingEndpoint == null) return false
        val m = map ?: return true
        val camera = visibleCamera?.invoke() ?: m.cameraPosition
        MapCam.animate(m, CameraPosition.Builder(camera).target(at.ml()).build(), ms = 220, native = nativeCamera)
        return true
    }


    fun setDestination(place: Place) {
        val plan = directions ?: return
        clearUnrelatedArea(place)
        directions = plan.replacingDestination(place)
        reloadRoutes()
    }
    /** Waze reports found along the route being planned, shown as icons on it before you go. */
    var routeReports by mutableStateOf<List<WazeAlert>>(emptyList())
    /** The place whose Reviews tab to open (its stars were tapped). */
    var showReviews by mutableStateOf<String?>(null)

    /** The road under a tap on the planned route, to ask whether to avoid it. */
    fun askAvoid(tap: LatLng) {
        val d = directions ?: return
        if (d.transit || d.mode != TravelMode.DRIVE) return
        val r = d.route ?: return
        val hit = Geo.project(tap, r.polyline)
        if (hit.offset >= 60) return
        val total = Geo.length(r.polyline)
        // Not the very start or end: the trip has to begin and finish somewhere.
        if (hit.along <= 150 || hit.along >= total - 150) return
        val at = Geo.point(r.polyline, hit.along)
        val road = r.maneuvers.lastOrNull { it.alongMeters <= hit.along + 1 }?.road
        avoidAsk = AvoidAsk(at, road)
    }

    /** A way round the road just tapped: the road map's router kept off it, with turn-by-turn from the open router. */
    fun avoidRoad() {
        val ask = avoidAsk ?: return
        avoidAsk = null
        val d = directions ?: return
        val r = d.route ?: return
        if (r.polyline.size < 2) return
        val name = ask.road ?: "that road"
        val points = d.avoid + ask.point
        val via = (if (d.reversed) d.stops.reversed() else d.stops).map { it.location }
        val from = r.polyline.first(); val to = r.polyline.last()
        val destId = d.destination.id
        avoidJob?.cancel()
        avoidBusy = true
        avoidJob = scope.launch {
            val found = Directions.avoiding(from, to, via, points)
            ensureActive()
            avoidBusy = false
            if (directions?.destination?.id != destId) return@launch
            if (found == null) {
                notice = "Couldn't find a way round $name."
                return@launch
            }
            if (directions?.mode != TravelMode.DRIVE) return@launch
            edit { it.copy(beforeAvoid = it.beforeAvoid ?: it.routes[TravelMode.DRIVE], avoid = points, avoidNames = it.avoidNames + name,
                routes = it.routes + (TravelMode.DRIVE to listOf(found)), selected = 0) }
            frameRoute()
        }
    }

    /** Back to the routes from before any road was avoided. */
    fun undoAvoid() {
        val before = directions?.beforeAvoid ?: return
        edit { it.copy(routes = it.routes + (TravelMode.DRIVE to before), avoid = emptyList(), avoidNames = emptyList(), beforeAvoid = null, selected = 0) }
        frameRoute()
    }

    private fun resetPlanRequests() {
        restoreRoutePreviewPanels()
        routePlanJob?.cancel()
        routePlanJob = null
        routeReports = emptyList()
        avoidAsk = null
        avoidJob?.cancel()
        avoidJob = null
        avoidBusy = false
        transitPlanJob?.cancel()
        transitPlanJob = null
        transitLoadedAt = 0L
        plannedStep = null
    }

    private val navigationFix: Fix? get() = location.last?.takeIf { it.ageMs in 0..120_000 && it.coord.isWebMercatorCoordinate() }
    private val startFix: Fix? get() = navigationFix?.takeIf { NavGlide.canStartGuidance(it.ageMs, it.accuracy) }

    private fun planEndpoints(): Pair<LatLng, LatLng>? {
        val d = directions?.takeUnless { it.missingOrigin } ?: return null
        fun fix() = if (d.startRequested) startFix else navigationFix
        if (d.start == null && (navigationFix?.ageMs ?: Long.MAX_VALUE) > 10_000) location.requestGuidanceFix()
        var here = fix()?.coord
        if (here == null) {
            location.start()
            here = fix()?.coord
        }
        val (from, to) = d.endpoints(here)
        val waiting = from == null || to == null
        edit { it.copy(waitingForLocation = waiting) }
        if (waiting && d.startRequested) location.requestGuidanceFix()
        return if (from != null && to != null) from to to else null
    }

    private fun loadPlan() {
        val d = directions ?: return
        if (d.transit) {
            loadTransit()
            return
        }
        val (from, to) = planEndpoints() ?: return
        if (!d.startRequested && d.stops.isEmpty() && d.trips == null && transitPlanJob?.isActive != true) {
            transitPlanJob = scope.launch {
                delay(700)
                try {
                    val page = TransitRouter.planMotisChain(from, to, d.transitTime, d.arriveBy, d.transitOptions,
                        settings.czechTransitSource, settings.noGoogle, null)
                    ensureActive()
                    // When Transitous has no coverage (e.g. Malta, Istanbul), leave trips = null so
                    // switching to the Transit tab runs loadTransit() with Google Transit fallback.
                    if (page.trips.isEmpty()) return@launch
                    transitLoadedAt = System.currentTimeMillis()
                    edit { live ->
                        if (live.trips != null) live else live.copy(trips = page.trips, trip = page.trips.fastestTripIndex(),
                            transitSource = page.provider.wire, transitFallback = page.fallbackReason != null,
                            transitEarlier = page.earlier, transitLater = page.later, transitQueryEndpoints = from to to, tripsError =
                            if (page.trips.isEmpty()) kt("No transit trips found here.", "Pro tuto trasu se nenašlo spojení.") else null)
                    }
                    enrichTransitPage(page.trips)
                    if (directions?.transit == true) frameRoute()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The transit tab may retry explicitly.
                }
            }
        }
        val via = d.orderedPlaces().drop(1).dropLast(1).filterNotNull().map { it.location }
        val heading = navigationFix?.takeIf { !d.reversed && d.start == null && it.ageMs <= 5_000 && it.accuracy <= 30 && it.speed >= 4 && it.courseKnown }?.course
        val modes = if (d.startRequested) listOf(d.mode) else TravelMode.entries.filter { it !in d.routes }.sortedBy { it != d.mode }
        if (modes.isEmpty()) return
        routePlanJob?.cancel()
        val vehicleProfile = settings.vehicleProfile
        val effective = VehicleProfiles.resolve(
            profile = vehicleProfile,
            ownedVignettes = settings.ownedVignettes,
            autoCountryVignette = settings.autoCountryVignette,
            points = listOf(from) + via + to,
            manualAvoidHighways = settings.avoidHighways,
            manualAvoidTolls = settings.avoidTolls,
        )
        val hw = d.avoidHighwaysOverride ?: effective.avoidHighways
        val tolls = d.avoidTollsOverride ?: effective.avoidTolls
        val google = !settings.noGoogle
        val mapboxToken = settings.activeMapboxToken
        if (!d.startRequested && !settings.noGoogle && settings.googleMapPlaces) {
            scope.launch(Dispatchers.IO) { AmbientPlacesCache.prefetch(KiteApp.app, to) }
        }
        val engines = modes.associateWith { d.engineOverride ?: settings.routeEngine(it) }
        edit {
            it.copy(
                loading = modes.toSet(),
                errors = it.errors - modes.toSet(),
                waitingForLocation = false,
                missingVignettes = effective.missingVignettes,
            )
        }
        val departAtIso = d.roadTimeMillis?.let { targetMs ->
            val approxSec = (d.route?.typicalSeconds ?: 1_800.0).toLong()
            val effectiveMs = if (d.roadArriveBy) max(System.currentTimeMillis(), targetMs - approxSec * 1_000L) else targetMs
            java.time.Instant.ofEpochMilli(effectiveMs)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))
        }
        routePlanJob = scope.launch {
            for (mode in modes) launch {
                val engine = engines.getValue(mode)
                val phased = engine == RouteEngine.VALHALLA && mode == TravelMode.DRIVE &&
                    !d.startRequested && via.isEmpty() && d.avoid.isEmpty()
                val fuelStop = mode == TravelMode.DRIVE && FuelPrices.isStation(d.destination)
                var door: LatLng? = null
                var smartDrivingEntrance: ArrivalHelp.DrivingEntrance? = null
                val result = try {
                    suspend fun routeTo(target: LatLng) = Directions.routes(from, target, mode, hw, tolls, google, via,
                        heading.takeIf { mode == TravelMode.DRIVE }, alternatives = !d.startRequested && !phased, mapboxToken = mapboxToken,
                        engine = engine, departAtIso = departAtIso.takeIf { mode == TravelMode.DRIVE }, preciseDestination = fuelStop)
                    // Smart entrance is opt-in: when disabled, go straight to routeTo(to) with zero delay.
                    if (d.smartEntranceEnabled && !fuelStop && !d.reversed && !d.useRawDestination &&
                        d.destination.category?.equals("Address", ignoreCase = true) != true) {
                        if (mode == TravelMode.WALK && d.destination.source in setOf("osm", "mapbox", "google")) {
                            door = withTimeoutOrNull(3_600) {
                                withContext(Dispatchers.Default) { ArrivalHelp.walkingEntrance(d.destination) }
                            }
                        } else if (mode == TravelMode.DRIVE) {
                            // Any non-Address destination may have a smarter car entrance (customer parking).
                            val candidates = withTimeoutOrNull(3_000) {
                                withContext(Dispatchers.IO) { ArrivalHelp.drivingEntrances(d.destination) }
                            }.orEmpty()
                            var chosen = candidates.firstOrNull()
                            val aiSession = AssistantSettings.session
                            if (aiSession != null && candidates.size >= 2) {
                                val aiPick = withTimeoutOrNull(2_400) {
                                    runCatching {
                                        aiSession.run { profile ->
                                            MapAssistant.pickBestDrivingEntrance(
                                                profile,
                                                d.destination,
                                                candidates,
                                                if (czechUi) "Czech" else "English",
                                            )
                                        }
                                    }.getOrNull()
                                }
                                if (aiPick != null && aiPick.first in candidates.indices) {
                                    chosen = candidates[aiPick.first].copy(reason = aiPick.second.takeIf(String::isNotBlank))
                                }
                            }
                            if (chosen != null) {
                                smartDrivingEntrance = chosen
                                door = chosen.location
                            }
                        }
                    }
                    val maxSnapDist = if (mode == TravelMode.DRIVE) 75.0 else 35.0
                    val entranceRoute = door?.let { entrance ->
                        try {
                            val candidate = routeTo(entrance)
                            candidate.copy(routes = candidate.routes.filter {
                                it.polyline.lastOrNull()?.distanceTo(entrance)?.let { meters -> meters <= maxSnapDist } == true
                            })
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    }
                    val preferred = if (entranceRoute != null && entranceRoute.routes.isNotEmpty()) entranceRoute else {
                        door = null
                        smartDrivingEntrance = null
                        routeTo(to)
                    }
                    if (mode == TravelMode.DRIVE && d.avoid.isNotEmpty()) {
                        val clear = preferred.routes.filterNot { Directions.touches(it.polyline, d.avoid) }
                        if (clear.isNotEmpty()) Directions.Result(clear)
                        else if (engine == RouteEngine.AUTO) {
                            Directions.avoiding(from, to, via, d.avoid)?.let { Directions.Result(listOf(it)) }
                                ?: Directions.Result(emptyList(), "No route found.")
                        } else Directions.Result(emptyList(), "The selected engine did not find a route that skips those roads.")
                    } else preferred
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Directions.Result(emptyList(), e.message)
                }
                ensureActive()
                var routes = result.routes.filter { it.polyline.size >= 2 }.let { valid ->
                    val adjusted = if (mode == TravelMode.DRIVE) VehicleProfiles.adjustForVehicle(valid, vehicleProfile) else valid
                    if (engine == RouteEngine.AUTO) Directions.deduplicateAndRank(adjusted)
                    else adjusted.sortedBy { it.durationSeconds }
                }
                if (routes.isNotEmpty()) {
                    val primaryRoute = routes.first()
                    scope.launch(Dispatchers.IO) { OfflineStore.cacheRoute(KiteApp.app, primaryRoute) }
                } else if (!Connectivity.online) {
                    val offlineRoute = withContext(Dispatchers.Default) {
                        OfflineStore.planOffline(KiteApp.app, from, to, mode, via)
                    }
                    routes = listOf(offlineRoute)
                }
                val error = Connectivity.explain(result.error ?: "Couldn't get a route just now. Try again in a moment.")
                val shouldStart = directions?.let { !it.transit && it.mode == mode && it.startRequested } == true
                val isLiveStart = shouldStart && d.startRequested && d.start == null && !d.reversed && d.useCurrentOrigin
                edit {
                    val updated = it.withRoadResult(mode, routes, from, error, shouldStart, isLiveStart)
                    when (mode) {
                        TravelMode.WALK -> updated.copy(
                            walkingEntrance = door.takeIf { routes.isNotEmpty() },
                            smartEntranceSearching = false,
                            smartEntranceNotFound = it.smartEntranceEnabled && door == null,
                        )
                        TravelMode.DRIVE -> updated.copy(
                            drivingEntrance = smartDrivingEntrance.takeIf { routes.isNotEmpty() },
                            smartEntranceSearching = false,
                            smartEntranceNotFound = it.smartEntranceEnabled && !fuelStop && smartDrivingEntrance == null,
                        )
                        else -> updated
                    }
                }
                if (mode == TravelMode.WALK) directions?.trips?.let(::recommendTransitWalk)
                if (shouldStart && routes.isNotEmpty()) {
                    if (directions?.let { !it.transit && it.mode == mode && it.startRequested } == true) startNavigation()
                }
                else if (directions?.let { !it.transit && it.mode == mode } == true) frameRoute()
                // Publish the first route immediately. Never change selection while filling the list.
                if (phased && !shouldStart && routes.isNotEmpty()) {
                    val first = routes.first()
                    val extra = optionalData("Valhalla alternatives") {
                        Directions.routes(from, door ?: to, mode, hw, tolls, google, via, heading,
                            alternatives = true, engine = engine).routes
                    }.orEmpty()
                    ensureActive()
                    if (directions?.routes?.get(mode)?.firstOrNull()?.id == first.id && directions?.startRequested == false) {
                        routes = withContext(Dispatchers.Default) {
                            val combined = routes.toMutableList()
                            for (candidate in VehicleProfiles.adjustForVehicle(extra, vehicleProfile)) {
                                if (candidate.polyline.size >= 2 && combined.none {
                                    Directions.sameRoads(it.polyline, candidate.polyline)
                                }) combined += candidate
                            }
                            combined.toList()
                        }
                        edit { live ->
                            if (live.startRequested || live.routes[mode]?.firstOrNull()?.id != first.id) live
                            else live.copy(routes = live.routes + (mode to routes))
                        }
                    }
                }
                if (mode == TravelMode.DRIVE && !d.startRequested && !tolls && settings.offerTollFreeRoute &&
                    routes.isNotEmpty() && d.avoid.isEmpty()) {
                    addTollFreeAlternative(routes) {
                        Directions.routes(from, to, mode, hw, avoidTolls = true, useGoogle = google,
                            via = via, alternatives = false, mapboxToken = mapboxToken, engine = engine)
                            .routes.firstOrNull()
                    }
                }
            }
        }
    }

    private suspend fun addTollFreeAlternative(routes: List<Route>, fetch: suspend () -> Route?) {
        val fastest = routes.first()
        suspend fun hasToll(route: Route) = withContext(Dispatchers.Default) { Valhalla.tolls(route.polyline)?.isNotEmpty() }
        val fastTolls = optionalData("Tolls") { withTimeoutOrNull(12_000) { hasToll(fastest) } } ?: return
        if (directions?.routes?.get(TravelMode.DRIVE)?.firstOrNull()?.id != fastest.id) return
        edit { it.copy(tollStatus = it.tollStatus + (fastest.id to fastTolls)) }
        if (!fastTolls) return
        val candidate = optionalData("Tolls") {
            withTimeoutOrNull(18_000) {
                val existing = routes.drop(1).take(2).firstOrNull { hasToll(it) == false }
                existing ?: fetch()?.takeIf { it.polyline.size >= 2 && hasToll(it) == false }
            }
        } ?: return
        val plan = directions ?: return
        if (plan.startRequested || plan.routes[TravelMode.DRIVE]?.firstOrNull()?.id != fastest.id) return
        val combined = if (routes.any { it.id == candidate.id }) routes else routes + candidate
        edit { it.copy(routes = it.routes + (TravelMode.DRIVE to combined), tollStatus = it.tollStatus + (candidate.id to false)) }
        if (!plan.transit && plan.mode == TravelMode.DRIVE && routeReplayJob == null && !glide.mapTouched) frameRoute()
    }

    /** Refresh the timetables and compare the selected trip with walking. */
    fun loadTransit() = requestTransitPage(null)

    fun moveTransitPage(earlier: Boolean) {
        val d = directions ?: return
        val cursor = if (earlier) d.transitEarlier else d.transitLater
        cursor?.let(::requestTransitPage)
    }

    private fun requestTransitPage(cursor: String?) {
        val d = directions?.takeIf { it.transit } ?: return
        transitPlanJob?.cancel()
        val (from, to) = (if (cursor != null) d.transitQueryEndpoints else planEndpoints()) ?: return
        if (d.stops.isNotEmpty()) {
            edit { it.copy(trips = emptyList(), transitEarlier = null, transitLater = null, transitPaging = false,
                tripsError = "Public transport can't go via stops. Remove the stops to see trains and buses.") }
            return
        }
        val googleCursor = GoogleTransitParser.parseCursor(cursor)
        if (googleCursor != null && settings.noGoogle) {
            requestTransitPage(null)
            return
        }
        val existingTrips = if (cursor != null || d.transitSource == "offline") d.trips.orEmpty() else emptyList()
        transitLoadedAt = System.currentTimeMillis()
        if (existingTrips.isNotEmpty()) {
            edit { it.copy(transitPaging = cursor != null, tripsError = null, transitPageError = null) }
        } else {
            edit { it.copy(trips = null, tripsError = null, trip = 0, recommendedWalk = null,
                transitEarlier = null, transitLater = null, transitSource = null, transitPaging = false,
                transitFallback = false, transitPageError = null) }
        }
        transitPlanJob = scope.launch {
            try {
                val compareAt = d.transitTime ?: System.currentTimeMillis()
                val lang = if (PlaceContentLanguage.czech) "cs" else "en"
                if (googleCursor != null) {
                    val existingKeys = existingTrips.mapTo(HashSet(), GoogleTransitParser::dedupKey)
                    var res = runCatching {
                        GoogleWebSession.planTransit(KiteApp.app, from, to, googleCursor.timeMillis, googleCursor.arriveBy, lang, d.transitOptions, googleCursor.tzOffsetSeconds)
                    }.getOrNull()
                    ensureActive()
                    var tz = res?.tzOffsetSeconds ?: googleCursor.tzOffsetSeconds
                    var fresh = res?.trips.orEmpty().distinctBy(GoogleTransitParser::dedupKey)
                        .filter { GoogleTransitParser.dedupKey(it) !in existingKeys }
                    // On infrequent headways (e.g. Malta 45–60 min buses), retry once with a wider shift.
                    if (fresh.isEmpty()) {
                        val widerMs = if (googleCursor.earlier) googleCursor.timeMillis - 60 * 60_000L else googleCursor.timeMillis + 45 * 60_000L
                        res = runCatching {
                            GoogleWebSession.planTransit(KiteApp.app, from, to, widerMs, googleCursor.arriveBy, lang, d.transitOptions, tz)
                        }.getOrNull()
                        ensureActive()
                        tz = res?.tzOffsetSeconds ?: tz
                        fresh = res?.trips.orEmpty().distinctBy(GoogleTransitParser::dedupKey)
                            .filter { GoogleTransitParser.dedupKey(it) !in existingKeys }
                    }
                    if (res == null && fresh.isEmpty()) {
                        edit { it.copy(transitPaging = false, transitPageError = transitPagingError()) }
                        return@launch
                    }
                    val combined = if (fresh.isNotEmpty()) {
                        (if (googleCursor.earlier) fresh + existingTrips else existingTrips + fresh)
                            .distinctBy(GoogleTransitParser::dedupKey)
                            .sortedBy { it.depart ?: Long.MAX_VALUE }
                    } else existingTrips
                    val newPick = if (fresh.isNotEmpty()) {
                        combined.indexOfFirst { it.id == fresh.first().id }.coerceAtLeast(0)
                    } else directions?.trip ?: 0
                    val anchor = googleCursor.timeMillis
                    val nextEarlier = if (fresh.isEmpty() && googleCursor.earlier) {
                        GoogleTransitParser.encodeCursor(true, anchor - 90 * 60_000L, true, tz)
                    } else GoogleTransitParser.buildEarlierCursor(combined, anchor, tz)
                    val nextLater = if (fresh.isEmpty() && !googleCursor.earlier) {
                        GoogleTransitParser.encodeCursor(false, anchor + 90 * 60_000L, false, tz)
                    } else GoogleTransitParser.buildLaterCursor(combined, anchor, tz)
                    edit { it.copy(trips = combined, trip = newPick, transitEarlier = nextEarlier, transitLater = nextLater,
                        transitQueryEndpoints = from to to, transitSource = "google", transitPaging = false, tripsError = null) }
                    if (directions?.transit == true) {
                        frameRoute()
                        directions?.pickedTrip?.let(::shapeGoogleTransitTrip)
                    }
                    return@launch
                }
                coroutineScope {
                    val walk = async {
                        d.routes[TravelMode.WALK]?.firstOrNull()
                            ?: try {
                                Directions.routes(from, to, TravelMode.WALK, useGoogle = !settings.noGoogle,
                                    alternatives = false, mapboxToken = settings.activeMapboxToken,
                                    engine = settings.walkEngine).routes.minByOrNull { it.durationSeconds }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                    }
                    val page = planTransitWithFallback(from, to, d.transitTime, d.arriveBy, d.transitOptions, cursor)
                    ensureActive()
                    if (page.trips.isEmpty() && existingTrips.isNotEmpty()) {
                        edit { it.copy(transitPaging = false, transitPageError = if (cursor != null) transitPagingError() else null) }
                        return@coroutineScope
                    }
                    val trips = if (cursor == null) page.trips else (existingTrips + page.trips)
                        .distinctBy(GoogleTransitParser::dedupKey).sortedBy { it.depart ?: Long.MAX_VALUE }
                    // A saved trip that was opened stays the picked connection when it is found again,
                    // whatever a delay did to its times; only once it is gone do its lines or speed decide.
                    val opened = openedPlan?.takeIf { cursor == null }
                    val sameRun = opened?.offlineTrip?.let { was -> trips.indexOfFirst { sameTransitTrip(it, was) } } ?: -1
                    if (opened != null && sameRun < 0) openedPlanGone = true
                    val preferred = when {
                        cursor != null -> trips.indexOfFirst { it.id == d.pickedTrip?.id }
                        sameRun >= 0 -> sameRun
                        d.preferredTransitLines.isNotEmpty() -> trips.indexOfFirst { it.savedLineKeys() == d.preferredTransitLines }
                        else -> -1
                    }
                    val pick = if (preferred >= 0) preferred else trips.fastestTripIndex()
                    edit { live -> live.copy(trips = trips, trip = pick.coerceAtLeast(0),
                        transitEarlier = if (cursor == d.transitLater && cursor != null) d.transitEarlier else page.earlier,
                        transitLater = if (cursor == d.transitEarlier && cursor != null) d.transitLater else page.later,
                        transitQueryEndpoints = from to to, transitSource = page.provider.wire,
                        transitFallback = live.transitFallback || page.fallbackReason != null, transitPaging = false,
                        transitPageError = null, tripsError = if (trips.isEmpty()) transitQueryMessage(page.status) else null) }
                    enrichTransitPage(page.trips)
                    if (directions?.transit == true) {
                        frameRoute()
                        if (page.provider == TransitProviderId.GOOGLE) directions?.pickedTrip?.let(::shapeGoogleTransitTrip)
                    }
                    val walking = walk.await()?.takeIf {
                        cursor == null && !d.transitOptions.wheelchair && it.polyline.size >= 2 && Transitous.walkIsFaster(it.durationSeconds, trips, compareAt, d.arriveBy)
                    }
                    if (walking != null) edit { it.copy(recommendedWalk = walking) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ensureActive()
                if (existingTrips.isNotEmpty()) {
                    edit { it.copy(transitPaging = false, transitPageError = transitPagingError().takeIf { cursor != null }) }
                } else {
                    edit { it.copy(trips = emptyList(), transitPaging = false, tripsError = Connectivity.explain("Couldn't reach the transit planner.")) }
                }
            }
        }
    }

    private val transitMotisProviders = setOf(TransitProviderId.OBEHY_MOTIS, TransitProviderId.TRANSITOUS)

    fun refreshTransitSource() {
        if (directions?.transit == true && transitGuidance == null) loadTransit()
    }

    fun enrichTransitPage(trips: List<TransitTrip>) {
        val candidates = trips.filter { trip ->
            trip.provider in transitMotisProviders && trip.rides.any { ride ->
                (ride.calls.firstOrNull()?.at ?: ride.path.firstOrNull())?.let(CzechGeography::isInCzechia) == true
            }
        }
        if (candidates.isEmpty()) return
        scope.launch {
            val requests = ObehyApi.enrichRequests(candidates)
            val responses = optionalData("Obehy enrichment") {
                requests.chunked(12).flatMap { ObehyApi.enrich(it) }
            } ?: return@launch
            val enriched = candidates.associate { it.id to ObehyApi.applyEnrichment(it, requests, responses) }
            edit { current -> current.copy(trips = current.trips?.map { enriched[it.id] ?: it }) }
        }
    }

    private fun transitPagingError() = kt("Could not load more departures. Tap Earlier or Later to retry.",
        "Další spoje se nepodařilo načíst. Opakujte tlačítkem Dříve nebo Později.")

    private fun transitQueryMessage(status: TransitQueryStatus): String = when (status) {
        TransitQueryStatus.UNAVAILABLE -> kt("The transit planner is unavailable.", "Plánovač spojení neodpovídá.")
        TransitQueryStatus.NO_DATA -> kt("No transit data for this area.", "Pro tuto oblast nejsou data veřejné dopravy.")
        else -> kt("No transit trips found here.", "Pro tuto trasu se nenašlo spojení.")
    }

    private suspend fun planTransitWithFallback(
        from: LatLng, to: LatLng, time: Long?, arriveBy: Boolean, options: TransitOptions, cursor: String? = null,
    ): TransitPage {
        val noGoogle = settings.noGoogle
        val preference = settings.czechTransitSource
        val motis = TransitRouter.planMotisChain(from, to, time, arriveBy, options, preference, noGoogle, cursor)
        if (motis.trips.isNotEmpty() || cursor != null || noGoogle || settings.noGoogle ||
            options.wheelchair || options.bicycle || options.modes.isEmpty()) return motis
        val result = optionalData("Google Transit") {
            GoogleWebSession.planTransit(KiteApp.app, from, to, time, arriveBy,
                if (PlaceContentLanguage.czech) "cs" else "en", options)
        } ?: return motis
        val trips = result.trips.distinctBy(GoogleTransitParser::dedupKey)
        if (trips.isEmpty()) return motis
        val anchor = time ?: System.currentTimeMillis()
        return TransitPage(trips, GoogleTransitParser.buildEarlierCursor(trips, anchor, result.tzOffsetSeconds),
            GoogleTransitParser.buildLaterCursor(trips, anchor, result.tzOffsetSeconds), TransitProviderId.GOOGLE,
            fallbackReason = motis.fallbackReason)
    }

    /** Asynchronously snaps Google Transit bus & walk legs onto real roads/footpaths via OSRM so they don't cut across water/blocks. */
    private fun shapeGoogleTransitTrip(trip: TransitTrip) {
        transitShapeJob?.cancel()
        transitShapeJob = scope.launch(Dispatchers.IO) {
            var changed = false
            var budget = 5
            for (leg in trip.legs) {
                if (budget <= 0) break
                ensureActive()
                if (leg.isWalk && leg.path.size >= 2) {
                    val start = leg.path.first()
                    val end = leg.path.last()
                    val straight = start.distanceTo(end)
                    if (straight in 30.0..5_000.0 && leg.path.size <= 6) {
                        budget--
                        val walkRoute = runCatching { OSRM.route(start, end, TravelMode.WALK).firstOrNull() }.getOrNull()
                        if (walkRoute != null && walkRoute.polyline.size >= 2 && Geo.length(walkRoute.polyline) <= straight * 2.5 + 250.0) {
                            leg.path = walkRoute.polyline
                            if (leg.walkSteps.isEmpty() && walkRoute.maneuvers.isNotEmpty()) leg.walkSteps = walkRoute.maneuvers
                            changed = true
                        }
                    }
                } else if (!leg.isWalk && leg.vehicle == TransitLeg.Vehicle.BUS) {
                    val stopCoords = leg.calls.map { it.at }.filter { it.isWebMercatorCoordinate() && (it.lat != 0.0 || it.lng != 0.0) }
                    if (stopCoords.size >= 2 && leg.path.size <= stopCoords.size + 1) {
                        budget--
                        val sampled = if (stopCoords.size <= 18) stopCoords else {
                            val step = (stopCoords.size - 1).toDouble() / 17.0
                            (0..17).map { stopCoords[(it * step).toInt().coerceIn(0, stopCoords.lastIndex)] }
                        }
                        val chainLen = Geo.length(sampled)
                        val road = runCatching {
                            OSRM.route(sampled.first(), sampled.last(), TravelMode.DRIVE, via = sampled.drop(1).dropLast(1)).firstOrNull()
                        }.getOrNull()
                        if (road != null && road.polyline.size >= 2 && Geo.length(road.polyline) <= chainLen * 1.85 + 350.0) {
                            leg.path = road.polyline
                            changed = true
                        }
                    }
                }
            }
            if (changed) {
                withContext(Dispatchers.Main) {
                    transitShapeVersion++
                    mapTick++
                }
            }
        }
    }

    fun showRecommendedWalk() {
        val route = directions?.recommendedWalk ?: return
        edit { it.copy(mode = TravelMode.WALK, transit = false, selected = 0,
            routes = it.routes + (TravelMode.WALK to listOf(route)), startRequested = false) }
        frameRoute()
    }

    fun frameRoute() {
        if (isGuiding) return
        val plan = directions ?: return
        if (plan.startRequested) return
        transitStepPreview = null
        plan.pickedTrip?.let { trip ->
            frameTransitPath(trip.path, bottomFraction = 0.49f, top = 168)
            mapTick++
            return
        }
        val route = plan.route ?: run { mapTick++; return }
        val bottomFrac = if (detent == SheetDetent.PEEK) 0.25f else 0.47f
        frame(plan.current.ifEmpty { listOf(route) }.flatMap { it.polyline },
            bottomFraction = bottomFrac, top = 148, flat = true, marginZoom = 0.40, duration = 580)
    }

    /** Switches between smart customer parking entrance and raw destination pin, then replans. */
    fun toggleRawDestination() {
        val d = directions ?: return
        directions = d.copy(useRawDestination = !d.useRawDestination, drivingEntrance = null, walkingEntrance = null)
        loadPlan()
    }

    /** Opts into smart entrance lookup for the active mode and recalculates the route. */
    fun activateSmartEntrance() {
        val d = directions ?: return
        if (d.reversed || d.smartEntranceSearching) return
        directions = d.copy(
            smartEntranceEnabled = true,
            useRawDestination = false,
            smartEntranceSearching = true,
            smartEntranceNotFound = false,
            drivingEntrance = null,
            walkingEntrance = null,
            routes = d.routes - d.mode,
            selected = 0,
            routeOrigins = d.routeOrigins - d.mode,
        )
        loadPlan()
    }

    /** Dismisses smart driving/walking entrance and recalculates the route to the original destination pin. */
    fun dismissSmartEntrance() {
        val d = directions ?: return
        directions = d.copy(
            smartEntranceEnabled = false,
            useRawDestination = true,
            smartEntranceSearching = false,
            smartEntranceNotFound = false,
            drivingEntrance = null,
            walkingEntrance = null,
            routes = d.routes - d.mode,
            selected = 0,
            routeOrigins = d.routeOrigins - d.mode,
        )
        loadPlan()
    }

    /** Clears the "no better entrance found" notice without replanning. */
    fun clearSmartEntranceNotice() {
        edit { it.copy(smartEntranceNotFound = false) }
    }

    private var sheetNudgeJob: Job? = null
    private var lastNudgedDetent: SheetDetent? = null

    /** Vela-style subtle immersive camera shift when a bottom sheet expands or collapses between PEEK and HALF. */
    fun nudgeCameraForSheetDetent(newDetent: SheetDetent) {
        if (isGuiding || glide.mapTouched || settings.reducedMotion) return
        if (newDetent == SheetDetent.FULL || newDetent == lastNudgedDetent) return
        lastNudgedDetent = newDetent
        sheetNudgeJob?.cancel()
        sheetNudgeJob = scope.launch {
            // Let the Compose sheet animation start smoothly before easing camera padding so both stay 60–120fps.
            delay(16L)
            val m = map ?: return@launch
            val current = visibleCamera?.invoke() ?: m.cameraPosition
            val target = current.target ?: return@launch
            val bottomFrac = when (newDetent) {
                SheetDetent.PEEK -> if (selected == null && results.isNotEmpty()) 0.16f else 0.24f
                SheetDetent.HALF -> 0.45f
                SheetDetent.FULL -> return@launch
            }
            val topDp = if (directions != null) 140 else 80
            val bottomDp = (mapHeightDp * bottomFrac).toInt().coerceAtLeast(60)
            val shifted = CameraPosition.Builder(current).target(target).build()
            MapCam.animate(m, shifted, padding = intArrayOf(0, topDp, 0, bottomDp), ms = 340, native = nativeCamera)
        }
    }

    /** Police risk within about a kilometre of you, from remembered and live Waze police reports. */
    fun updateAreaRisk(live: List<WazeAlert>) {
        val fix = location.last
        if (!settings.wazeOn || !settings.policeRisk || !settings.wazePolice || location.reducedAccuracy || fix == null ||
            fix.accuracy > 200 || fix.ageMs > 120_000) { areaRisk = null; return }
        val here = fix.coord
        val d = 0.0096 / max(cos(here.lat * PI / 180), 0.2) * 0.62
        val line = listOf(LatLng(here.lat, here.lng - d), LatLng(here.lat, here.lng + d))
        val near = live.count { it.kind == WazeAlert.Kind.POLICE && settings.shows(it) && it.location.distanceTo(here) < 1_500 }
        areaRisk = if (near > 0) PoliceRisk.score(line, WazeHistory.reports, near, radius = 900.0) else null
    }

    // Navigation

    private var navZoomSteps = 0
    private var navigationCameraUntil = 0L

    fun startTransitNavigation() {
        val d = directions ?: return
        val trip = d.pickedTrip?.takeIf { it.legs.isNotEmpty() } ?: return
        if (isGuiding) return
        val destination = d.orderedPlaces().last() ?: currentWaypoint() ?: return
        endCruise()
        resetPlanRequests()
        directions = null
        browseFollowing = false
        guidanceCompass = false
        val session = TransitGuidance(trip, destination)
        transitGuidance = session
        location.last?.let { session.observe(it) }
        settings.trip = null
        resumeOffer = null
        location.setNavigating(true)
        DriveService.start(KiteApp.app, "Using transit with Kite")
        transitClockJob = scope.launch {
            while (transitGuidance === session && session.phase != TransitGuidance.Phase.COMPLETE) {
                delay(5_000)
                session.tick(System.currentTimeMillis(), transitLive[session.leg?.tripId])
                if (session.phase == TransitGuidance.Phase.WALK && session.fasterCheckedLeg != session.legIndex) {
                    checkFasterTransitConnection(session)
                }
            }
        }
        session.prepareLeg()
        setTransitLeg(session)
    }

    private fun setTransitLeg(session: TransitGuidance) {
        stopTransitOverview()
        transitWalkJob?.cancel()
        transitBoardJob?.cancel()
        transitDeparturesJob?.cancel()
        session.walking?.stop()
        session.walking = null
        glide.stop()
        navZoomSteps = 0
        transitCameraAt = 0
        val leg = session.leg
        if (leg == null) {
            location.setNavigating(false)
            DriveService.stop(KiteApp.app)
        } else when (session.phase) {
            TransitGuidance.Phase.WALK -> walkTransitLeg(session, location.last)
            TransitGuidance.Phase.BOARD -> {
                (leg.calls.firstOrNull()?.at ?: leg.path.firstOrNull())?.let {
                    frame(listOf(it), bottomFraction = 0.23f, top = 135)
                }
                DriveService.show(KiteApp.app, kt("Board ${leg.line} at ${leg.fromName}", "Nastupte na linku ${leg.line} na zastávce ${leg.fromName}"), leg.headsign ?: leg.toName)
                val first = leg.calls.firstOrNull()
                if (first?.stopId != null && leg.tripId != null && leg.provider in transitMotisProviders) {
                    transitDeparturesJob = scope.launch {
                        while (transitGuidance === session && session.phase == TransitGuidance.Phase.BOARD) {
                            val board = withContext(Dispatchers.Default) {
                                TransitRouter.motisFor(leg.provider).departures(first.at, stopId = first.stopId, stopName = first.name)
                            }
                            if (transitGuidance === session && session.leg === leg)
                                session.liveDeparture = board?.departures?.firstOrNull { it.tripId == leg.tripId }
                            delay(40_000)
                        }
                    }
                }
            }
            else -> {}
        }
        mapTick++
    }

    private fun walkTransitLeg(session: TransitGuidance, fix: Fix?) {
        val leg = session.leg ?: return
        if (!leg.isWalk || transitWalkJob?.isActive == true) return
        val destination = session.trip.legs.getOrNull(session.legIndex + 1)?.takeUnless { it.isWalk }?.let {
            it.calls.firstOrNull()?.at ?: it.path.firstOrNull()
        } ?: leg.path.lastOrNull()
        val freshFix = fix?.takeIf { it.ageMs in 0..15_000 && it.accuracy in 0.0..65.0 }
        val origin = freshFix?.coord ?: leg.path.firstOrNull()
        if (destination == null || origin == null) {
            session.walkingError = true
            return
        }
        val name = leg.toName.takeUnless { it.isBlank() || it == "END" } ?: session.destination.name
        if (freshFix != null && freshFix.accuracy <= 35 && origin.distanceTo(destination) < 23 && leg.distanceMeters < 80) {
            advanceTransitLeg()
            return
        }
        val end = Place("transit-walk:${session.legIndex}", name, destination, "transitous")
        val index = session.legIndex
        session.walkingError = false
        transitWalkJob = scope.launch {
            val route = if (settings.walkEngine == RouteEngine.AUTO && leg.walkSteps.isNotEmpty() &&
                leg.path.size >= 2 && origin.distanceTo(leg.path.first()) < 50) {
                Route(TravelMode.WALK, leg.path, leg.distanceMeters, leg.durationSeconds, null, null,
                    leg.walkSteps.map { it.copy() }.toMutableList(), source = "transitous")
            } else Directions.routes(origin, destination, TravelMode.WALK, useGoogle = !settings.noGoogle, mapboxToken = settings.activeMapboxToken,
                engine = settings.walkEngine).routes.firstOrNull()
            if (transitGuidance !== session || session.legIndex != index) return@launch
            if (route == null) {
                session.walkingError = true
                frame(leg.path, bottomFraction = 0.24f, top = 135)
                return@launch
            }
            val walking = Navigator(route, end, emptyList(), scope, transitWalk = true)
            session.walking = walking
            navigationFix?.let { now ->
                walking.handle(now)
                if (walking.arrived) { advanceTransitLeg(); return@launch }
                followCamera(walking, now)
            }
            mapTick++
        }
    }

    fun retryTransitWalk() {
        val session = transitGuidance ?: return
        walkTransitLeg(session, location.last)
    }

    fun boardTransit() {
        val session = transitGuidance ?: return
        val leg = session.leg ?: return
        if (session.phase != TransitGuidance.Phase.BOARD || session.boarding) return
        session.boarding = true
        transitBoardJob = scope.launch {
            val tracker = withContext(Dispatchers.Default) { TransitRide(leg) }
            if (transitGuidance !== session || session.leg !== leg) return@launch
            transitDeparturesJob?.cancel()
            stopTransitOverview()
            session.board(tracker)
            location.last?.let { session.observe(it) }
            frame(leg.path, bottomFraction = 0.24f, top = 148)
            DriveService.show(KiteApp.app, kt("Riding ${leg.line}", "Jedete linkou ${leg.line}"), kt("Get off at ${leg.toName}", "Vystupte na zastávce ${leg.toName}"))
            mapTick++
        }
    }

    fun advanceTransitLeg() {
        val session = transitGuidance ?: return
        session.advance()
        setTransitLeg(session)
    }

    fun replanTransit() {
        val destination = transitGuidance?.destination ?: return
        endNavigation()
        openDirections(destination)
        showTransit()
    }

    /** Load live alternative transit trips from the current location while staying in active transit navigation. */
    fun fetchTransitAlternatives() {
        val session = transitGuidance ?: return
        val from = location.last?.coord
            ?: session.leg?.calls?.firstOrNull()?.at
            ?: session.leg?.path?.firstOrNull()
            ?: return
        val to = session.destination.location
        transitAltJob?.cancel()
        transitAlternativesLoading = true
        transitAlternativesError = null
        transitAltJob = scope.launch {
            try {
                val options = directions?.transitOptions ?: TransitOptions()
                val trips = planTransitWithFallback(from, to, null, false, options).trips
                ensureActive()
                if (transitGuidance !== session) return@launch
                val sorted = trips.filter { it.legs.isNotEmpty() }.sortedBy { it.arrive ?: it.depart ?: Long.MAX_VALUE }
                transitAlternatives = sorted
                if (sorted.isEmpty()) {
                    transitAlternativesError = kt("No alternative connections found right now.", "Teď se nepodařilo najít jiné spoje.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (transitGuidance === session) {
                    transitAlternativesError = Connectivity.explain(kt("Couldn't load alternative connections.", "Nepodařilo se načíst alternativní spoje."))
                }
            } finally {
                if (currentCoroutineContext().isActive) transitAlternativesLoading = false
            }
        }
    }

    /** 1-tap "Missed my ride" ("Ujel mi spoj" / SkipRide): immediately finds and switches to the next replacement connection. */
    fun skipMissedTransitRide() {
        val session = transitGuidance ?: return
        if (transitSkipping) return
        val activeLeg = session.leg
        val from = location.last?.coord
            ?: activeLeg?.calls?.firstOrNull()?.at
            ?: activeLeg?.path?.firstOrNull()
            ?: return
        val to = session.destination.location
        val skippedTripId = activeLeg?.takeUnless { it.isWalk }?.tripId
            ?: session.trip.legs.drop(session.legIndex).firstOrNull { !it.isWalk }?.tripId
        transitAltJob?.cancel()
        transitSkipping = true
        transitAlternativesError = null
        transitAltJob = scope.launch {
            try {
                val options = directions?.transitOptions ?: TransitOptions()
                val departAfter = System.currentTimeMillis() + 45_000L
                val page = planTransitWithFallback(from, to, departAfter, false, options)
                ensureActive()
                if (transitGuidance !== session) return@launch
                val replacements = page.trips
                    .filter { it.legs.isNotEmpty() }
                    .filter { t -> skippedTripId == null || t.rides.firstOrNull()?.tripId != skippedTripId }
                    .sortedBy { it.arrive ?: it.depart ?: Long.MAX_VALUE }
                val best = replacements.firstOrNull()
                if (best != null) {
                    switchTransitTrip(best)
                } else {
                    transitAlternatives = page.trips.filter { it.legs.isNotEmpty() }
                    transitAlternativesError = kt("No later replacement found right now.", "Další náhradní spoj se teď nepodařilo najít.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (transitGuidance === session) {
                    transitAlternativesError = Connectivity.explain(kt("Couldn't find the next connection.", "Nepodařilo se najít náhradní spoj."))
                }
            } finally {
                if (currentCoroutineContext().isActive) transitSkipping = false
            }
        }
    }

    /** Quiet walk-phase check: if an earlier/faster connection saves >= 3 minutes, surface a calm 1-tap suggestion. */
    private fun checkFasterTransitConnection(session: TransitGuidance) {
        if (transitFasterJob?.isActive == true) return
        val legIdx = session.legIndex
        session.fasterCheckedLeg = legIdx
        val nextRide = session.trip.legs.drop(legIdx + 1).firstOrNull { !it.isWalk } ?: return
        val currentArrive = session.trip.arrive ?: return
        val now = System.currentTimeMillis()
        val nextDep = transitLive[nextRide.tripId]?.board?.departure ?: nextRide.depart ?: return
        if (nextDep - now < 180_000L) return
        val from = location.last?.coord ?: return
        val to = session.destination.location
        transitFasterJob = scope.launch {
            try {
                val page = planTransitWithFallback(from, to, now, false, TransitOptions())
                ensureActive()
                if (transitGuidance !== session || session.phase != TransitGuidance.Phase.WALK || session.legIndex != legIdx) return@launch
                val best = page.trips
                    .filter { it.legs.isNotEmpty() && it.arrive != null }
                    .filter { it.rides.firstOrNull()?.tripId != nextRide.tripId }
                    .minByOrNull { it.arrive!! } ?: return@launch
                val savedMs = currentArrive - best.arrive!!
                if (savedMs >= 180_000L) {
                    session.offerFasterWay(best, ((savedMs + 30_000L) / 60_000L).toInt().coerceAtLeast(3))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Silent background check — never disturb the user on failure.
            }
        }
    }

    /** "I'm already on board" ("Už jedu ve spoji"): discovers transit vehicles within ~400 m of current GPS. */
    fun loadAboardCandidates() {
        val at = location.last?.coord ?: viewport.first
        aboardJob?.cancel()
        aboardLoading = true
        aboardError = null
        aboardCandidates = null
        aboardJob = scope.launch {
            try {
                val found = TransitAboard.findNearby(at, settings.czechTransitSource)
                ensureActive()
                aboardCandidates = found
                if (found.isEmpty()) {
                    aboardError = kt(
                        "No transit vehicles detected within 400 m right now.",
                        "V okruhu 400 m se teď nepodařilo najít žádné vozidlo MHD.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                aboardError = Connectivity.explain(kt("Couldn't scan nearby vehicles.", "Nepodařilo se vyhledat vozidla v okolí."))
            } finally {
                if (currentCoroutineContext().isActive) aboardLoading = false
            }
        }
    }

    /** Plans the rest of the journey directly from a moving [candidate] vehicle and selects/switches into it. */
    fun planFromAboardVehicle(candidate: TransitAboard.Candidate, onDone: () -> Unit = {}) {
        val userAt = location.last?.coord ?: candidate.position
        val destination = transitGuidance?.destination
            ?: directions?.orderedPlaces()?.lastOrNull()
            ?: return
        val options = directions?.transitOptions ?: TransitOptions()
        aboardJob?.cancel()
        aboardPlanning = true
        aboardError = null
        aboardJob = scope.launch {
            try {
                val planned = TransitAboard.planFromVehicle(
                    candidate = candidate,
                    userAt = userAt,
                    destination = destination.location,
                    options = options,
                    preferred = settings.czechTransitSource,
                    noGoogle = settings.noGoogle,
                )
                ensureActive()
                if (planned == null || planned.legs.isEmpty()) {
                    aboardError = kt("Couldn't plan onward connection from this vehicle.", "Z tohoto spoje se nepodařilo naplánovat zbytek cesty.")
                    return@launch
                }
                if (transitGuidance != null) {
                    switchTransitTrip(planned)
                    // User is already on board the first ride leg: enter RIDE phase immediately!
                    if (transitGuidance?.phase == TransitGuidance.Phase.BOARD) boardTransit()
                } else {
                    edit { d ->
                        val merged = listOf(planned) + d.trips.orEmpty().filterNot { it.id == planned.id }
                        d.copy(
                            trips = merged,
                            trip = 0,
                            tripsError = null,
                            transitSource = planned.provider.wire,
                        )
                    }
                    frameRoute()
                }
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                aboardError = Connectivity.explain(kt("Couldn't plan onward connection.", "Nepodařilo se naplánovat pokračování cesty."))
            } finally {
                if (currentCoroutineContext().isActive) aboardPlanning = false
            }
        }
    }

    /** Seamlessly switch active transit navigation to [trip] without ending guidance or dropping GPS. */
    fun switchTransitTrip(trip: TransitTrip) {
        val old = transitGuidance ?: return
        if (trip.legs.isEmpty()) return
        transitAltJob?.cancel()
        transitFasterJob?.cancel()
        transitClockJob?.cancel()
        transitWalkJob?.cancel()
        transitBoardJob?.cancel()
        transitDeparturesJob?.cancel()
        old.walking?.stop()
        transitAlternatives = null
        transitAlternativesLoading = false
        transitAlternativesError = null
        transitSkipping = false
        val session = TransitGuidance(trip, old.destination)
        transitGuidance = session
        location.last?.let { session.observe(it) }
        transitClockJob = scope.launch {
            while (transitGuidance === session && session.phase != TransitGuidance.Phase.COMPLETE) {
                delay(5_000)
                session.tick(System.currentTimeMillis(), transitLive[session.leg?.tripId])
                if (session.phase == TransitGuidance.Phase.WALK && session.fasterCheckedLeg != session.legIndex) {
                    checkFasterTransitConnection(session)
                }
            }
        }
        session.prepareLeg()
        setTransitLeg(session)
    }

    /** Load live alternative routes from the current position during active driving/cycling/walking navigation. */
    fun openNavAlternativesOnMap() {
        val n = nav?.takeUnless { it.arrived } ?: return
        val cached = navAlternatives
        if (!cached.isNullOrEmpty()) {
            previewNavAlternatives(cached.first())
            fetchNavAlternatives(previewOnMap = true)
            return
        }
        navigationPlace = null
        navigatingStep = null
        n.following = false
        navAlternativePreview = n.route
        val remaining = n.progress?.let { Geo.slice(n.route.polyline, it.alongMeters, Geo.length(n.route.polyline)) }
            ?: n.route.polyline
        frame(remaining.filter(LatLng::isWebMercatorCoordinate),
            bottomFraction = 0.26f, top = 72, flat = true, duration = if (settings.reducedMotion) 0 else 420)
        mapTick++
        fetchNavAlternatives(previewOnMap = true)
    }

    fun fetchNavAlternatives(previewOnMap: Boolean = false) {
        val n = nav ?: return
        val from = location.last?.coord ?: n.route.polyline.firstOrNull() ?: return
        val to = n.destination.location
        val mode = n.route.mode
        val via = n.stops.map { it.location }
        val heading = location.last?.takeIf { mode == TravelMode.DRIVE && it.speed >= 4 && it.courseKnown }?.course
        val effective = VehicleProfiles.resolve(
            profile = settings.vehicleProfile,
            ownedVignettes = settings.ownedVignettes,
            autoCountryVignette = settings.autoCountryVignette,
            points = listOf(from) + via + to,
            manualAvoidHighways = settings.avoidHighways,
            manualAvoidTolls = settings.avoidTolls,
        )
        val engine = n.engineOverride ?: settings.routeEngine(mode)
        navAltJob?.cancel()
        navAlternativesLoading = true
        navAlternativesError = null
        navAltJob = scope.launch {
            try {
                val res = Directions.routes(
                    from, to, mode,
                    avoidHighways = if (mode == TravelMode.DRIVE) effective.avoidHighways else false,
                    avoidTolls = if (mode == TravelMode.DRIVE) effective.avoidTolls else false,
                    useGoogle = !settings.noGoogle,
                    via = via,
                    heading = heading,
                    alternatives = true,
                    mapboxToken = settings.activeMapboxToken,
                    engine = engine,
                )
                ensureActive()
                if (nav !== n) return@launch
                val list = res.routes.sortedBy { it.durationSeconds }
                navAlternatives = list
                if (list.isEmpty()) {
                    navAlternativesError = kt("No alternative routes available right now.", "Žádné alternativní trasy nejsou k dispozici.")
                } else if (previewOnMap && navAlternativePreview != null) {
                    previewNavAlternatives(list.first())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (nav === n) {
                    navAlternativesError = Connectivity.explain(kt("Couldn't load alternative routes.", "Nepodařilo se načíst alternativní trasy."))
                }
            } finally {
                if (currentCoroutineContext().isActive) navAlternativesLoading = false
            }
        }
    }

    fun previewNavAlternatives(route: Route) {
        val n = nav?.takeUnless { it.arrived } ?: return
        val alternatives = navAlternatives.orEmpty()
        if (alternatives.none { it.id == route.id }) return
        navigationPlace = null
        navigatingStep = null
        n.following = false
        navAlternativePreview = route
        val remaining = n.progress?.let { Geo.slice(n.route.polyline, it.alongMeters, Geo.length(n.route.polyline)) }
            ?: n.route.polyline
        frame((alternatives.flatMap { it.polyline } + remaining).filter(LatLng::isWebMercatorCoordinate),
            bottomFraction = 0.26f, top = 72, flat = true, duration = if (settings.reducedMotion) 0 else 480)
        mapTick++
    }

    fun selectNavAlternative(id: String) {
        if (navAlternativePreview == null) return
        navAlternatives?.firstOrNull { it.id == id }?.let { navAlternativePreview = it }
    }

    fun closeNavAlternativePreview() {
        navAlternativePreview = null
        recenterNav()
        mapTick++
    }

    /** Switch active turn-by-turn navigation to [route] without interrupting GPS or voice guidance. */
    fun switchNavRoute(route: Route) {
        val n = nav ?: return
        navAltJob?.cancel()
        navAlternativePreview = null
        navAlternatives = null
        navAlternativesLoading = false
        navAlternativesError = null
        n.switchRoute(route)
        rememberTrip(n)
        recenterNav()
        mapTick++
    }

    fun stopTransitOverview() {
        if (transitGuidance?.overviewing == true) map?.cancelTransitions()
        transitGuidance?.overviewing = false
    }

    fun previewTransitJourney() {
        val journey = transitGuidance ?: return
        transitStepPreview = null
        val path = journey.trip.path
        if (path.isEmpty()) return
        stopTransitOverview()
        journey.overviewing = true
        journey.following = false
        journey.walking?.following = false
        frameTransitPath(path, bottomFraction = 0.49f, top = 132)
    }

    fun followTransit() {
        val session = transitGuidance ?: return
        transitStepPreview = null
        stopTransitOverview()
        session.following = true
        session.walking?.let { walking ->
            glide.recenter()
            walking.following = true
            location.last?.let { followCamera(walking, it) }
            return
        }
        if (session.phase == TransitGuidance.Phase.BOARD) {
            val leg = session.leg
            (leg?.calls?.firstOrNull()?.at ?: leg?.path?.firstOrNull())?.let {
                frame(listOf(it), bottomFraction = 0.22f, top = 135)
            }
        } else location.last?.let {
            transitCameraAt = 0
            focusTransitRide(session, it)
        }
    }

    private fun focusTransitRide(session: TransitGuidance, f: Fix) {
        val m = map ?: return
        if (!session.following || glide.mapTouched || session.phase != TransitGuidance.Phase.RIDE || f.accuracy > 75) return
        val time = android.os.SystemClock.elapsedRealtime()
        if (time - transitCameraAt < 1200 || m.cameraPosition.target?.kite()?.distanceTo(f.coord)?.let { it < 24 } == true) return
        transitCameraAt = time
        MapCam.animate(m, CameraPosition.Builder().target(f.coord.ml()).zoom(if (glide.compactViewport) 16.8 else 15.4).tilt(0.0).bearing(0.0).build(), ms = 500)
    }

    fun startNavigation() {
        stopRouteReplay(restore = false)
        boundaryJob?.cancel()
        highlightedArea = null
        clearActiveObehyLine()
        val plan = directions ?: return
        if (plan.transit || isGuiding) return
        if (plan.missingOrigin) {
            pickingOrigin = true
            return
        }
        if (!plan.startRequested) restoreRoutePreviewPanels()
        val fix = startFix?.takeIf { it.ageMs <= 12_000 }
        if (fix == null) {
            edit { it.copy(startRequested = true, waitingForLocation = true) }
            if (!plan.startRequested) restorePendingStartCamera()
            location.requestGuidanceFix()
            return
        }
        edit { it.copy(startRequested = true, waitingForLocation = false) }
        val d = directions ?: return
        val staleOrigin = !d.startRequested && d.start == null && !d.reversed &&
            d.routeOrigins[d.mode]?.distanceTo(fix.coord)?.let { it > max(30.0, fix.accuracy * 1.5) } == true
        when (val start = if (staleOrigin) RoadStart.FindRoute else d.roadStart(fix.coord)) {
            RoadStart.WaitForLocation -> edit { it.copy(waitingForLocation = true) }
            RoadStart.FindRoute -> {
                centerForNavigationStart(fix)
                if (!plan.startRequested || d.mode !in d.loading) loadPlan()
            }
            is RoadStart.ConnectToPlan -> {
                resetPlanRequests()
                directions = DirectionsState(start.destination, mode = d.mode, stops = start.stops, startRequested = true,
                    avoid = d.avoid, avoidNames = d.avoidNames, engineOverride = d.engineOverride,
                    smartEntranceEnabled = settings.autoSmartEntrance)
                centerForNavigationStart(fix)
                loadPlan()
            }
            is RoadStart.Follow -> startGuidance(d, start.route, fix)
            null -> Unit
        }
    }

    private fun startGuidance(d: DirectionsState, route: Route, fix: Fix) {
        val recalculateWhenOffRoute = d.readyToStartRouteId == route.id &&
            d.routeOrigins[d.mode]?.distanceTo(fix.coord)?.let { it > 95.0 } == true

        val flyFrom = if (settings.navigationEntry == NavigationEntry.FLYOVER && !settings.reducedMotion && !glide.mapTouched) {
            visibleCamera?.invoke() ?: map?.cameraPosition
        } else null
        endCruise()
        resetPlanRequests()
        directions = null
        browseFollowing = false
        val destination = d.walkingEntrance?.takeIf { route.mode == TravelMode.WALK && !d.reversed }
            ?.let { d.destination.copy(location = it) } ?: d.destination
        val n = Navigator(route, destination, d.stops, scope, rejoinAtStart = recalculateWhenOffRoute,
            engineOverride = d.engineOverride)
        preparedRoadControls?.let { (id, controls) ->
            if (id == route.id) {
                n.usePreparedControls(controls)
                n.previewCameras = previewCameras
            } else controls.cancel()
        }
        preparedRoadControls = null
        if (d.mode == TravelMode.DRIVE) n.avoid = d.avoid
        settings.driveLook = settings.defaultGuidanceLook
        navZoomSteps = 0
        navigationCameraUntil = android.os.SystemClock.elapsedRealtime() + 10_000L
        guidanceCompass = false
        glide.recenter()
        n.following = true
        nav = n
        n.onFinished = { if (nav === n) endNavigation() }
        n.onEstimate = { estimate ->
            if (nav === n) {
                n.handle(estimate, estimated = true)
                followCamera(n, estimate)
                driveNote(n)
                mapTick++
            }
        }
        resumeOffer = null
        // Match first fix and take control smoothly with one camera update instead of two back-to-back.
        n.handle(fix)
        followCamera(n, fix, flyFrom)
        rememberTrip(n)
        location.setNavigating(true)
        location.requestGuidanceFix()
        scope.launch {
            delay(220)
            if (nav === n) {
                DriveService.start(KiteApp.app)
                driveNote(n)
            }
        }
        if (route.mode == TravelMode.DRIVE && settings.downloadMapOnDriveStart) {
            scope.launch {
                delay(1_200)
                if (nav === n) RouteOfflineStore.download(route, destination.name, automatic = true)
            }
        }
        mapTick++
    }

    internal fun restorePendingStartCamera() {
        if (directions?.startRequested == true && !glide.mapTouched) {
            navigationFix?.let(::centerForNavigationStart)
        }
    }

    private fun centerForNavigationStart(fix: Fix) {
        if (mapNavigator?.following == true) return
        val m = map ?: return
        browseFollowing = false
        val mode = directions?.mode
        m.cancelTransitions()
        val metersAcross = if (mode == TravelMode.WALK) 155.0 else 320.0
        if (settings.navigationEntry == NavigationEntry.FLYOVER && !settings.reducedMotion) return
        val animated = settings.navigationEntry != NavigationEntry.IMMEDIATE && !settings.reducedMotion
        val initialAcross = NavGlide.entryAcross(metersAcross, if (animated) 0.0 else 1.0)
        MapCam.animate(m, CameraPosition.Builder().target(fix.coord.ml())
            .zoom(MapCam.zoomFor(initialAcross, fix.lat, mapWidthDp) + 0.45)
            .tilt(0.0).bearing(0.0).padding(0.0, 0.0, 0.0, 0.0).build(), ms = 0, native = nativeCamera)
    }

    fun endNavigation() {
        liveRouteStops = null
        navigatingStep = null
        navStopPreview = null
        navOverview = false
        guidanceCompass = false
        resetPlanRequests()
        stopTransitOverview()
        transitWalkJob?.cancel()
        transitWalkJob = null
        transitBoardJob?.cancel()
        transitClockJob?.cancel()
        transitDeparturesJob?.cancel()
        transitAltJob?.cancel()
        transitFasterJob?.cancel()
        aboardJob?.cancel()
        navAltJob?.cancel()
        transitAlternatives = null
        transitAlternativesLoading = false
        transitAlternativesError = null
        transitSkipping = false
        aboardCandidates = null
        aboardLoading = false
        aboardPlanning = false
        aboardError = null
        navAlternativePreview = null
        navAlternatives = null
        navAlternativesLoading = false
        navAlternativesError = null
        transitGuidance?.walking?.stop()
        transitGuidance = null
        navigationPlace = null
        placingStop = false
        stopPinWasFollowing = false
        closeStopSearch(restore = false)
        addingStop = false
        nav?.stop()
        glide.stop()
        nav = null
        settings.trip = null
        location.setNavigating(false)
        DriveService.stop(KiteApp.app)
        directions = null
        showSteps = false
        browseFollowing = false
        resetCamera()
        mapTick++
    }

    fun recenterNav(closer: Boolean = false) {
        navigatingStep = null
        navAlternativePreview = null
        navOverview = false
        val n = mapNavigator ?: return
        if (closer) navZoomSteps = max(navZoomSteps, 5)
        if (transitGuidance?.walking != null) {
            followTransit()
            return
        }
        navigationCameraUntil = android.os.SystemClock.elapsedRealtime() + 10_000L
        val wasFollowing = n.following
        n.following = true
        if (!wasFollowing && !settings.reducedMotion) {
            glide.smoothRecenter(visibleCamera?.invoke())
        } else {
            glide.recenter()
        }
        (navigationFix ?: location.last)?.let { followCamera(n, it) }
    }

    private var pendingZoomTarget: Double? = null
    private var pendingZoomAt = 0L

    private fun animateZoomStep(step: Double) {
        val camera = visibleCamera?.invoke() ?: map?.cameraPosition ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        val base = pendingZoomTarget?.takeIf { now - pendingZoomAt < 380L } ?: camera.zoom
        val targetZoom = (base + step).coerceIn(2.0, 21.5)
        pendingZoomTarget = targetZoom
        pendingZoomAt = now
        val next = CameraPosition.Builder(camera).zoom(targetZoom).build()
        if (nativeCamera?.invoke(next, 240) != true) {
            map?.let { MapCam.animate(it, next, ms = 240, native = null, keepPadding = true) }
        }
    }

    fun zoomBrowse(step: Int) = animateZoomStep(step * 1.0)

    fun zoomNavigation(step: Int) {
        val n = mapNavigator ?: return
        if (n.following) {
            navZoomSteps = (navZoomSteps + step).coerceIn(-6, 12)
            // Gentle 1.24× per tap with double-filtered S-curve ease in NavGlide (no harsh jump).
            glide.setManualZoomScale(1.0 / 1.24.pow(navZoomSteps))
        } else {
            animateZoomStep(step * 0.65)
        }
    }

    fun previewPlannedStep(step: Maneuver) {
        val m = map ?: return
        plannedStep = step
        detent = SheetDetent.PEEK
        val camera = visibleCamera?.invoke() ?: m.cameraPosition
        val preview = CameraPosition.Builder(camera).target(step.location.ml()).zoom(16.8).tilt(0.0).build()
        MapCam.animate(m, preview, padding = intArrayOf(0, 100, 0, (mapHeightDp * 0.40f).toInt()), ms = 260, native = nativeCamera)
        mapTick++
    }

    fun clearPlannedStep() {
        plannedStep = null
        frameRoute()
    }

    fun previewTransitStep(
        leg: TransitLeg, at: LatLng? = null, plannerLegIndex: Int? = null,
    ) {
        val m = map ?: return
        val journey = transitGuidance
        val trip = journey?.trip ?: directions?.pickedTrip ?: departurePreview ?: return
        val path = leg.path.ifEmpty { leg.calls.map { it.at }.distinct() }
        val center = at ?: path.firstOrNull()
        journey?.let {
            it.following = false
            it.overviewing = true
            it.walking?.following = false
        }
        transitStepPreview = TransitStepPreview(trip.id, leg, path, at, plannerLegIndex)
        detent = SheetDetent.HALF
        if (center == null) return
        val lowerInset = if (journey == null) 0.52f else 0.23f
        if (at == null && path.size >= 2) {
            val top = if (plannerLegIndex != null) 54 else if (journey == null) 168 else 138
            frameTransitPath(path, bottomFraction = lowerInset, top = top)
        } else {
            val camera = visibleCamera?.invoke() ?: m.cameraPosition
            MapCam.animate(m, CameraPosition.Builder(camera).target(center.ml()).zoom(16.6).tilt(0.0).bearing(0.0).build(),
                padding = intArrayOf(0, 120, 0, (mapHeightDp * lowerInset).toInt()), ms = 260, native = nativeCamera)
        }
    }

    fun previewNavTurn(turn: Maneuver) {
        val n = mapNavigator ?: return
        val m = map ?: return
        val current = visibleCamera?.invoke() ?: m.cameraPosition
        n.following = false
        navStopPreview = null
        navigatingStep = turn
        val preview = CameraPosition.Builder(current).target(turn.location.ml()).zoom(16.8)
            .tilt(if (settings.driveLook == MapLook.TILTED) 24.0 else 0.0).build()
        MapCam.animate(m, preview, padding = intArrayOf(0, 100, 0, 45), ms = if (settings.reducedMotion) 0 else 210, native = nativeCamera)
    }

    /** Smoothly flies camera to inspect a planned intermediate stop and opens its detailed place card directly. */
    fun previewNavStop(stop: Place) {
        val n = mapNavigator ?: return
        val m = map ?: return
        val current = visibleCamera?.invoke() ?: m.cameraPosition
        n.following = false
        navigatingStep = null
        navOverview = false
        navStopPreview = stop
        if (!n.arrived) navigationPlace = stop
        val from = current.target?.kite()
        val dist = from?.distanceTo(stop.location) ?: 0.0
        val dur = if (settings.reducedMotion) 0 else MapCam.placeDuration(dist, kotlin.math.abs(16.2 - current.zoom))
        val preview = CameraPosition.Builder(current)
            .target(stop.location.ml())
            .zoom(16.2)
            .tilt(if (settings.driveLook == MapLook.TILTED) 30.0 else 0.0)
            .bearing(0.0)
            .build()
        val bottomPad = (mapHeightDp * 0.48f).toInt().coerceAtLeast(220)
        MapCam.animate(m, preview, padding = intArrayOf(0, 110, 0, bottomPad), ms = dur, native = nativeCamera)
        mapTick++
    }

    fun returnFromNavStopPreview() {
        navStopPreview = null
        navigationPlace = null
        navigatingStep = null
        navOverview = false
        if (mapNavigator == null) return
        recenterNav()
    }

    /** Show the whole remaining trip; the camera stops following until re-centered. */
    fun overviewNav() {
        navigatingStep = null
        navStopPreview = null
        navigationPlace = null
        val n = nav ?: return
        n.following = false
        navOverview = true
        val line = n.progress?.let { Geo.slice(n.route.polyline, it.alongMeters, Geo.length(n.route.polyline)) } ?: n.route.polyline
        frame(line, bottomFraction = 0.24f, top = 136)
    }

    private fun locationChanged(f: Fix) {
        if (location.reducedAccuracy || f.accuracy > 200) areaRisk = null
        val waiting = directions?.takeIf { it.waitingForLocation }
        if (waiting != null) {
            if (waiting.startRequested && (f.ageMs > 12_000 || !NavGlide.canStartGuidance(f.ageMs, f.accuracy))) return
            edit { it.copy(waitingForLocation = false) }
            if (waiting.startRequested) startNavigation() else loadPlan()
            if (isGuiding) return
        }
        val transit = transitGuidance
        if (transit != null) {
            val walking = transit.walking
            if (transit.phase == TransitGuidance.Phase.WALK && walking == null && transit.walkingError &&
                f.ageMs in 0..15_000 && f.accuracy in 0.0..35.0 &&
                transit.leg?.path?.lastOrNull()?.distanceTo(f.coord)?.let { it <= 20 } == true) {
                advanceTransitLeg()
            } else if (transit.phase == TransitGuidance.Phase.WALK && walking != null) {
                transit.observe(f)
                walking.handle(f)
                if (walking.arrived) advanceTransitLeg()
                else {
                    if (settings.learnTransitWalkingPace) transit.sampleWalkingPace(f)?.let { sample ->
                        val previous = settings.learnedWalkingPace
                        settings.transitWalkingPace = if (previous == null) sample else previous * 0.8 + sample * 0.2
                    }
                    followCamera(walking, f)
                    driveNote(walking)
                    mapTick++
                }
            } else if (transit.observe(f)) advanceTransitLeg()
            else if (transit.shouldAutoBoard(f)) boardTransit()
            else {
                if (transit.phase == TransitGuidance.Phase.RIDE && transit.vehicleTrackedByGps) mapTick++
                focusTransitRide(transit, f)
            }
            return
        }
        val n = nav ?: run { cruiseCheck(f); followBrowse(f, entering = false); return }
        n.handle(f)
        followCamera(n, f)
        tripCheck(n)
        driveNote(n)
        mapTick++
    }

    /**
     * Driving with no route: after a few seconds above about 15 mph with nothing open, switch to the
     * driving view (speed, limit, cameras, road name). Opening a place or a route, or parking, ends it.
     */
    private fun cruiseCheck(f: Fix) {
        cruise?.let { c ->
            if (directions != null || selected != null || results.isNotEmpty()) { endCruise(); return }
            c.handle(f)
            mapTick++
            return
        }
        // After the ✕, wait until the car has stood still a minute before offering it again.
        if (cruiseClosed) {
            if (f.speedKnown && f.speed < 1.5) {
                val t = cruiseClosedStill ?: f.timeMillis.also { cruiseClosedStill = it }
                if (f.timeMillis - t > 60_000) cruiseClosed = false
            } else cruiseClosedStill = null
            return
        }
        if (!settings.autoDrive || tab != AppTab.MAP || searching || query.isNotBlank() || directions != null || selected != null || results.isNotEmpty() || picking != null) {
            movingSince = null
            return
        }
        val (go, since) = Cruise.shouldStart(f, movingSince)
        movingSince = since
        if (go) startCruise(f)
    }

    private fun startCruise(f: Fix) {
        val c = Cruise(scope)
        cruise = c
        c.onParked = { if (cruise === c) endCruise() }
        movingSince = null
        location.setNavigating(true)
        browseFollowing = true
        showLayers = false
        c.handle(f)
        followBrowse(f, entering = true)
        mapTick++
    }

    /** Back to the map; [closed] is the ✕, which keeps it away until the next stop. */
    fun endCruise(closed: Boolean = false) {
        val c = cruise ?: return
        c.stop()
        cruise = null
        movingSince = null
        if (closed) { cruiseClosed = true; cruiseClosedStill = null }
        if (nav == null) {
            location.setNavigating(false)
            browseFollowing = false
            if (directions == null && selected == null) resetCamera()
        }
        mapTick++
    }

    fun recenterCruise() {
        if (cruise == null) return
        val f = location.last ?: return
        browseFollowing = true
        followBrowse(f, entering = true)
    }

    private data class LiveRouteStops(val polyline: List<LatLng>, val stops: List<Place>, val distances: List<Double>)
    private var liveRouteStops: LiveRouteStops? = null

    private fun distancesToLiveStops(n: Navigator): List<Double> {
        val stops = n.stops
        if (stops.isEmpty()) return emptyList()
        val line = n.route.polyline
        liveRouteStops?.takeIf { it.polyline === line && it.stops === stops }?.let { return it.distances }
        val cumulative = Geo.cumulative(line)
        val distances = stops.mapNotNull { stop ->
            Geo.project(stop.location, line, cumulative).takeIf { it.offset <= 150 }?.along
        }
        liveRouteStops = LiveRouteStops(line, stops, distances)
        return distances
    }

    fun toggleNavigationPause() {
        val n = nav ?: return
        if (!n.togglePaused()) return
        navigationFix?.let { followCamera(n, it) }
        driveNote(n)
        mapTick++
    }

    /** The next turn, arrival time and full route progress in the drive notification. */
    private fun driveNote(n: Navigator) {
        if (n.paused) {
            DriveService.show(KiteApp.app, kt("Navigation paused", "Navigace pozastavena"), n.destination.name)
            return
        }
        val p = n.progress ?: return
        if (n.arrived) {
            DriveService.show(KiteApp.app, kt("You have arrived", "Dorazili jste do cíle"), n.destination.name)
            return
        }
        val m = n.nextManeuver
        val turn = if (m == null || m.type == ManeuverType.ARRIVE)
            kt("Continue to ${n.destination.name}", "Pokračujte do cíle ${n.destination.name}")
            else "${Fmt.distance(p.distanceToNext)} · ${kt(SpokenText.forScreen(m.instruction), m.czechInstruction())}"
        val distance = if (m == null || m.type == ManeuverType.ARRIVE) p.remainingMeters else p.distanceToNext
        val chip = Fmt.distance(distance)
        val arrival = kt("Arrive ${Fmt.arrival(p.remainingSeconds)} · ${Fmt.distance(p.remainingMeters)} to go",
            "Příjezd v ${Fmt.arrival(p.remainingSeconds)} · zbývá ${Fmt.distance(p.remainingMeters)}")
        val estimate = if (n.speedMps >= 2.0 && distance > 30 && m != null && m.type != ManeuverType.ARRIVE) {
            val seconds = (distance / n.speedMps).toInt()
            val time = if (seconds < 60) "${(seconds / 5 * 5).coerceAtLeast(5)} s" else Fmt.duration(seconds.toDouble())
            kt("About $time to turn", "K odbočení asi $time")
        } else null
        DriveService.show(KiteApp.app, turn, listOfNotNull(estimate, arrival).joinToString(" · "), chip, m?.type) {
            LiveTripProgress.build(n.destination.name, p.alongMeters, p.remainingMeters, n.roadTraffic, distancesToLiveStops(n))
        }
    }

    private fun tripCheck(n: Navigator) {
        if (n.arrived) {
            if (settings.trip != null) settings.trip = null
        } else if (System.currentTimeMillis() - tripSavedAt > 60_000 || settings.trip?.stops?.size != n.stops.size ||
            settings.trip?.destination?.id != n.destination.id) {
            rememberTrip(n)
        }
    }

    private fun followCamera(n: Navigator, f: Fix, flyFrom: CameraPosition? = null) {
        val p = n.progress
        // Further out on long stretches, closer in and flatter just before a turn (see NavZoom).
        // Then the zoom setting (Closer, Normal, Wider) and the 3D, 2D or north-up button.
        val rawView = if (n.route.mode == TravelMode.WALK) NavZoom.View(135.0, 40.0)
            else NavZoom.view(f.speed, p?.distanceToNext, n.nextManeuver?.type, n.route.mode == TravelMode.DRIVE)
        val exit = n.nextManeuver
        val closeup = if (settings.junctionCloseup && n.route.mode == TravelMode.DRIVE &&
            exit != null && NavigationDrawing.isExitApproach(exit)) {
            NavigationDrawing.junctionFocus(p?.distanceToNext, f.speed)
        } else 0.0
        val view = NavZoom.View(rawView.across * (1.0 - 0.12 * closeup),
            rawView.pitch * (1.0 - 0.55 * closeup)).applying(settings.mapZoom, settings.driveLook)
        glide.look = if (settings.driveNorthUp && !guidanceCompass) MapLook.NORTH else settings.driveLook
        glide.setPhoneHeading(phoneHeading.takeIf { guidanceCompass })
        val across = if (n.route.mode == TravelMode.DRIVE && android.os.SystemClock.elapsedRealtime() < navigationCameraUntil)
            min(view.across, 350.0 * settings.mapZoom.scale) else view.across
        glide.setManualZoomScale(1.0 / 1.24.pow(navZoomSteps))
        glide.fix(n, f, across, view.pitch, animateEntry = settings.navigationEntry != NavigationEntry.IMMEDIATE && !settings.reducedMotion, flyFrom = flyFrom)
    }

    /** 2D or 3D perspective, saved for the next drive. */
    fun cycleDriveLook() {
        settings.driveLook = if (settings.driveLook == MapLook.TILTED) MapLook.FLAT else MapLook.TILTED
        browseLook = settings.driveLook
        settings.browseMapLook = browseLook
        settings.driveNorthUp = false
        recenterNav()
    }

    var guidanceCompass by mutableStateOf(false); private set
    var indoorCompass by mutableStateOf(false); private set
    val currentCompass: Boolean get() = when {
        indoorView != null -> indoorCompass
        mapNavigator != null -> guidanceCompass
        isGuiding || cruise != null || streetView != null || directions != null || offlineSelecting || tab != AppTab.MAP -> false
        else -> !settings.browseNorthUp
    }
    /** Keeps the sensor gently active on the browse map so the blue dot's heading cone always shows where you face. */
    val compassSensorActive: Boolean get() =
        currentCompass || (LocationService.authorized && tab == AppTab.MAP && mapNavigator == null && cruise == null && streetView == null)
    var phoneHeading: Double? = null; private set
    var refreshPosition: (() -> Unit)? = null

    fun toggleDriveCompass() {
        val n = mapNavigator ?: return
        guidanceCompass = !guidanceCompass
        if (!n.following) recenterNav()
        glide.look = if (settings.driveNorthUp && !guidanceCompass) MapLook.NORTH else settings.driveLook
        glide.setPhoneHeading(phoneHeading.takeIf { guidanceCompass })
        refreshPosition?.invoke()
    }

    fun toggleIndoorCompass() {
        indoorCompass = !indoorCompass
        if (indoorCompass) phoneHeading?.let(::rotateBrowsingMap) else indoorNorth()
        refreshPosition?.invoke()
    }

    fun applyBrowseDefault(look: MapLook) {
        if (isGuiding || browseLook == look) return
        browseLook = look
        if (browseFollowing) location.last?.let { followBrowse(it, entering = true) }
        else if (directions == null && selected == null) resetCamera()
    }

    fun cycleBrowseLook(ctx: android.content.Context) {
        browseLook = if (browseLook == MapLook.TILTED) MapLook.FLAT else MapLook.TILTED
        settings.browseMapLook = browseLook
        settings.driveLook = browseLook
        val fix = location.last
        if (browseFollowing && fix != null) followBrowse(fix, entering = true)
        else resetCamera()
    }

    private var headingOverlayAt = 0L
    private var headingOverlayDeg = Double.NaN

    fun headingChanged(heading: Double) {
        phoneHeading = heading
        if (currentCompass) {
            if (mapNavigator != null && indoorView == null) {
                glide.setPhoneHeading(heading)
            } else {
                rotateBrowsingMap(heading)
            }
        }
        val at = android.os.SystemClock.elapsedRealtime()
        val delta = if (headingOverlayDeg.isNaN()) 999.0 else Geo.diff(heading, headingOverlayDeg)
        // When the entire map rotates with the compass, mutating GeoJSON 15x/sec over 3D buildings stalls frames.
        val minInterval = if (currentCompass) 480L else 180L
        val minDelta = if (currentCompass) 8.0 else 3.0
        if (delta >= minDelta && at - headingOverlayAt >= minInterval) {
            headingOverlayAt = at
            headingOverlayDeg = heading
            refreshPosition?.invoke()
        }
    }

    var rotateMapBearing: ((Double) -> Boolean)? = null
    private var compassTarget = 0.0
    private var compassMotion: Job? = null

    private fun rotateBrowsingMap(heading: Double) {
        compassTarget = heading
        if (compassMotion?.isActive == true || glide.mapTouched) return
        compassMotion = scope.launch {
            var shown = visibleCamera?.invoke()?.bearing ?: map?.cameraPosition?.bearing ?: return@launch
            var previous = 0L
            while (currentCompass || compassTarget == 0.0) {
                val now = kotlinx.coroutines.android.awaitFrame()
                if (glide.mapTouched || mapNavigator != null && indoorView == null) break
                val m = map ?: break
                val turn = NavGlide.shortestTurn(shown, compassTarget)
                val dt = if (previous == 0L) 1.0 / 60 else ((now - previous) / 1e9).coerceIn(0.0, 0.05)
                previous = now
                if (abs(turn) < 0.15) {
                    if (!currentCompass) {
                        if (shown != compassTarget) {
                            shown = compassTarget
                            if (rotateMapBearing?.invoke(shown) != true) {
                                val current = m.cameraPosition
                                m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(current).bearing(shown).build()))
                            }
                        }
                        break
                    }
                    // Sleep until phoneHeading actually moves instead of spinning at 120Hz forever.
                    delay(48)
                    previous = 0L
                    shown = visibleCamera?.invoke()?.bearing ?: shown
                    continue
                }
                shown = (shown + turn * (1 - exp(-dt / 0.028)) + 360) % 360
                if (rotateMapBearing?.invoke(shown) != true) {
                    val current = m.cameraPosition
                    m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(current).bearing(shown).build()))
                }
            }
        }
    }

    fun toggleBrowseCompass() {
        settings.browseNorthUp = !settings.browseNorthUp
        if (settings.browseNorthUp) rotateBrowsingMap(0.0) else phoneHeading?.let(::rotateBrowsingMap)
        refreshPosition?.invoke()
    }

    private var lastNavCenteredAt: LatLng? = null
    fun tapNavigationLocation() {
        val coord = location.last?.coord
        val closer = mapNavigator?.following == true && coord != null &&
            lastNavCenteredAt?.distanceTo(coord)?.let { it < 18 } == true
        lastNavCenteredAt = coord
        recenterNav(closer)
    }

    /**
     * In 3D or 2D off a route, keeps you in the middle with the map facing the way you're going, as you
     * move. Pinching to zoom is kept; dragging the map, or opening a place, stops it until Centre on me.
     */
    private fun followBrowse(f: Fix, entering: Boolean, closer: Boolean = false) {
        val m = map ?: return
        if (!browseFollowing || nav != null) return
        if (!entering && (selected != null || results.isNotEmpty() || directions != null || indoorView != null || glide.mapTouched)) return
        val current = visibleCamera?.invoke() ?: m.cameraPosition
        val compassActive = !settings.browseNorthUp
        val inCruise = cruise != null
        val course = when {
            settings.browseNorthUp -> 0.0
            inCruise -> if (f.courseKnown && f.speed > 1.2) f.course
                else if (entering) (phoneHeading ?: f.course.takeIf { f.courseKnown } ?: current.bearing)
                else current.bearing
            entering -> phoneHeading ?: f.course.takeIf { f.courseKnown } ?: current.bearing
            else -> current.bearing
        }
        val meters = if (closer) 72.0 else if (browseLook == MapLook.TILTED) 700.0 else 950.0
        val zoom = if (entering) max(current.zoom, MapCam.zoomFor(meters, f.lat, mapWidthDp)) else current.zoom
        val movedMeters = current.target?.kite()?.distanceTo(f.coord) ?: Double.MAX_VALUE
        if (!entering) {
            if (inCruise) {
                if (movedMeters < 3.0 && Geo.diff(current.bearing, course) < 3.0) return
            } else {
                if (compassActive && movedMeters < 12.0) return
                if (!compassActive && movedMeters < 9.0 && Geo.diff(current.bearing, course) < 4.0) return
            }
        }
        val pos = CameraPosition.Builder().target(f.coord.ml()).zoom(zoom).tilt(browsePitch).bearing(course).build()
        MapCam.animate(m, pos, ms = if (entering) 300 else if (inCruise) 220 else if (compassActive) 160 else 260, native = nativeCamera)
    }

    // Map

    private val browsePitch: Double get() = if (browseLook == MapLook.TILTED) 48.0 else 0.0

    private var lastCenteredAt: LatLng? = null

    fun centerOnUser(ctx: android.content.Context, closer: Boolean = false) {
        val loc = location.last
        if (map == null || loc == null) {
            if (location.denied) LocationService.openSettings(ctx) else location.start()
            return
        }
        val close = closer || browseFollowing && lastCenteredAt?.distanceTo(loc.coord)?.let { it < 18 } == true
        lastCenteredAt = loc.coord
        browseFollowing = true
        followBrowse(loc, entering = true, closer = close)
    }

    private fun resetCamera() {
        val m = map ?: return
        val c = visibleCamera?.invoke() ?: m.cameraPosition
        MapCam.animate(m, CameraPosition.Builder(c).tilt(browsePitch)
            .bearing(if (settings.browseNorthUp) 0.0 else phoneHeading ?: c.bearing).build(), ms = 290, native = nativeCamera)
    }

    fun showRadarOverview() {
        val map = map ?: return
        if (isGuiding) return
        val camera = visibleCamera?.invoke() ?: map.cameraPosition
        val at = camera.target ?: return
        browseFollowing = false
        MapCam.animate(map, CameraPosition.Builder().target(at).zoom(7.5).tilt(0.0).bearing(0.0).build(),
            ms = 440, native = nativeCamera)
    }

    /** A spot on the map, close up (a report along the route). */
    fun showSpot(p: LatLng) {
        val m = map ?: return
        browseFollowing = false
        MapCam.animate(m, CameraPosition.Builder().target(p.ml()).zoom(15.0).build(), ms = 500)
    }

    data class IndoorView(val place: Place, val plan: IndoorMaps.Plan, val floor: String,
                          val feature: IndoorMaps.Feature? = null, val guideTarget: LatLng? = null)
    var indoorView by mutableStateOf<IndoorView?>(null)
        private set
    var placeIndoorPlan by mutableStateOf<Pair<String, IndoorMaps.Plan>?>(null)
        private set
    private val knownIndoor = mutableListOf<IndoorMaps.Plan>()
    private val indoorMisses = mutableMapOf<String, Long>()

    suspend fun probeIndoor(place: Place?) {
        placeIndoorPlan = null
        if (place == null) return
        val cached = knownIndoor.firstOrNull { it.covers(place.location) }
        if (cached == null && !Connectivity.online) return
        val checked = indoorMisses[place.id] ?: 0L
        if (cached == null && System.currentTimeMillis() - checked < 5 * 60_000) return
        if (cached == null) delay(450)
        val plan = cached ?: IndoorMaps.plan(place.location)
        if (selected?.id != place.id) return
        if (plan == null) {
            if (indoorMisses.size >= 24) indoorMisses.remove(indoorMisses.keys.first())
            indoorMisses[place.id] = System.currentTimeMillis()
        } else {
            placeIndoorPlan = place.id to plan
            if (cached == null) {
                if (knownIndoor.size >= 6) knownIndoor.removeAt(0)
                knownIndoor.add(plan)
            }
        }
    }

    fun openIndoor(place: Place) {
        val plan = placeIndoorPlan?.takeIf { it.first == place.id }?.second ?: return
        val facility = plan.features.filter { it.name != null && place.name.equals(it.name, ignoreCase = true) }
            .minByOrNull { it.center.distanceTo(place.location) }
        val floor = facility?.floors?.firstOrNull() ?: plan.floors.firstOrNull { it == "0" } ?: plan.floors.lastOrNull() ?: return
        indoorCompass = false
        indoorView = IndoorView(place, plan, floor, facility)
        val points = plan.building ?: plan.features.filter { floor in it.floors }.flatMap { it.geometry }
        frame(points, bottomFraction = 0.18f, top = 108, flat = true)
    }

    fun setIndoorFloor(floor: String) {
        indoorView = indoorView?.copy(floor = floor, feature = null, guideTarget = null)
    }

    fun selectIndoor(at: LatLng): Boolean {
        val view = indoorView ?: return false
        val named = view.plan.features.asSequence().filter { view.floor in it.floors && it.name != null }
        val feature = named.filter { it.covers(at) || it.center.distanceTo(at) < 14 }
            .minByOrNull { it.center.distanceTo(at) }
        if (feature != view.feature) indoorView = view.copy(feature = feature, guideTarget = null)
        return true
    }

    fun closeIndoor() {
        indoorView = null
        resetCamera()
        selected?.let { frame(listOf(it.location), bottomFraction = 0.32f) }
    }

    private fun indoorPlace(feature: IndoorMaps.Feature): Place {
        val name = feature.name.orEmpty()
        return Place("indoor:${feature.center.lat},${feature.center.lng}:$name", name,
            feature.center, "osm", category = feature.category ?: feature.kind)
    }

    fun openIndoorPlace(feature: IndoorMaps.Feature) {
        indoorView = null
        select(indoorPlace(feature))
    }

    fun pickOfflineViewport() {
        preserveSettingsSubscreen = true
        tab = AppTab.MAP
        offlineSelecting = true
        browseFollowing = false
        indoorNorth()
    }

    fun indoorNorth() {
        val m = map ?: return
        val camera = visibleCamera?.invoke() ?: m.cameraPosition
        MapCam.animate(m, CameraPosition.Builder(camera).bearing(0.0).tilt(0.0).build(),
            native = nativeCamera, keepPadding = true, ms = 240)
    }

    fun locateIndoors(context: android.content.Context) {
        val m = map ?: return
        val fix = navigationFix
        if (fix == null) {
            if (!location.authorized) centerOnUser(context) else location.start()
            return
        }
        val camera = visibleCamera?.invoke() ?: m.cameraPosition
        MapCam.animate(m, CameraPosition.Builder(camera).target(fix.coord.ml()).tilt(0.0)
            .zoom(20.0).build(), native = nativeCamera, ms = 260)
    }

    fun guideIndoors(feature: IndoorMaps.Feature) {
        val view = indoorView ?: return
        indoorView = view.copy(guideTarget = feature.center)
        if (navigationFix == null) location.start()
    }

    fun stopIndoorGuide() { indoorView = indoorView?.copy(guideTarget = null) }

    var entranceLabel by mutableStateOf("")
        private set
    fun showStationEntrance(at: LatLng, label: String = "") {
        entranceLabel = label
        mapNavigator?.following = false
        transitGuidance?.following = false
        val m = map ?: return
        if (transitStopInfo != null) {
            // The card steps aside so the entrance can be seen; where it stood and where the map
            // looked are kept, so Back brings both back instead of closing the stop.
            if (entranceReturn == null) entranceReturn = transitStopDetent to (visibleCamera?.invoke() ?: m.cameraPosition)
            transitStopDetent = SheetDetent.PEEK
        } else if (!isGuiding) detent = SheetDetent.PEEK
        MapCam.animate(m, CameraPosition.Builder(m.cameraPosition).target(at.ml()).zoom(18.6).build(),
            padding = intArrayOf(0, 60, 0, (mapHeightDp * 0.30f).toInt()), ms = 230, native = nativeCamera)
        stationEntrance = at
        stationEntranceJob?.cancel()
        if (transitStopInfo == null) stationEntranceJob = scope.launch { delay(4_000); stationEntrance = null }
    }

    private var stationEntranceJob: Job? = null
    var stationEntrance by mutableStateOf<LatLng?>(null)
        private set
    /** The stop card's size and the map's view from before an entrance of the stop was shown. */
    private var entranceReturn: Pair<SheetDetent, CameraPosition?>? = null

    var profileRoute by mutableStateOf<Route?>(null)
        private set
    var profileProbe by mutableStateOf<LatLng?>(null)
        private set
    val routeProfiles = RouteProfiles(scope)
    private var profileWasFollowing = false

    fun openProfile(route: Route) {
        profileWasFollowing = mapNavigator?.following == true
        mapNavigator?.following = false
        profileRoute = route
        frame(route.polyline, bottomFraction = 0.57f, top = 56, flat = true, marginZoom = 0.23)
    }

    fun closeProfile() {
        val restore = profileWasFollowing
        profileWasFollowing = false
        profileRoute = null
        profileProbe = null
        pathSectionHighlight = null
        if (restore) recenterNav()
    }

    fun scrubProfile(at: LatLng) {
        pathSectionHighlight = null
        profileProbe = at
    }

    var pathSectionHighlight by mutableStateOf<Pair<String, Valhalla.PathSection>?>(null)

    fun framePathSection(route: Route, section: Valhalla.PathSection) {
        if (directions?.route?.id != route.id && mapNavigator?.route?.id != route.id) return
        pathSectionHighlight = route.id to section
        profileProbe = null
        if (profileRoute != null) return
        val points = Geo.slice(route.polyline, section.from, section.to)
        if (points.size < 2) return
        mapNavigator?.following = false
        detent = SheetDetent.PEEK
        frame(points, bottomFraction = 0.30f, top = 58)
    }

    var routeReplay by mutableStateOf<RouteReplayFrame?>(null)
        private set
    private var routeReplayJob: Job? = null

    fun replayRoute(route: Route) {
        val d = directions ?: return
        if (isGuiding || d.transit || d.route?.id != route.id || route.polyline.size < 2) return
        stopRouteReplay(restore = false)
        val line = route.polyline
        val distances = Geo.cumulative(line)
        val total = distances.last()
        if (!total.isFinite() || total < 10) return
        detent = SheetDetent.HALF
        browseFollowing = false
        val speed = if (route.mode == TravelMode.DRIVE) 20.0 else 6.0
        val duration = routeReplayDuration(total, route.mode == TravelMode.DRIVE)
        val contextWidth = (total * 400.0 / duration * 2.8).coerceIn(0.0, 7_000.0)
        routeReplayJob = scope.launch {
            val start = android.os.SystemClock.elapsedRealtime()
            while (directions?.route?.id == route.id) {
                val map = this@AppModel.map ?: break
                val elapsed = android.os.SystemClock.elapsedRealtime() - start
                val progress = (elapsed.toDouble() / duration).coerceIn(0.0, 1.0)
                val along = total * progress
                val point = Geo.point(line, along, distances)
                val next = route.maneuvers.firstOrNull { it.alongMeters > along && it.type != ManeuverType.DEPART }
                val remaining = next?.let { it.alongMeters - along }
                val cameraView = NavZoom.view(speed, remaining, next?.type, route.mode == TravelMode.DRIVE)
                val bearing = Geo.bearing(Geo.point(line, max(0.0, along - 8), distances),
                    Geo.point(line, min(along + 22, total), distances))
                val camera = CameraPosition.Builder().target(point.ml())
                    .zoom(MapCam.zoomFor(max(cameraView.across, contextWidth), point.lat, mapWidthDp))
                    .bearing(bearing).tilt(if (settings.driveLook == MapLook.TILTED && contextWidth < 1_200) cameraView.pitch else 0.0).build()
                MapCam.animate(map, camera, intArrayOf(0, 95, 0, (mapHeightDp * 0.49f).toInt()), 380, nativeCamera)
                routeReplay = RouteReplayFrame(if (next == null || remaining == null) d.destination.name
                    else "${Fmt.distance(remaining)} · ${next.instruction}", progress.toFloat())
                if (elapsed >= duration) {
                    delay(380)
                    break
                }
                delay(400)
            }
            routeReplay = null
            routeReplayJob = null
            frameRoute()
        }
    }

    fun stopRouteReplay(restore: Boolean = true) {
        val active = routeReplayJob ?: return
        routeReplayJob = null
        routeReplay = null
        active.cancel()
        if (restore) frameRoute()
    }

    fun showWholeTransitTrip() {
        detent = SheetDetent.HALF
        frameRoute()
    }

    private fun frameTransitPath(path: List<LatLng>, bottomFraction: Float, top: Int) {
        val points = path.filter(LatLng::isWebMercatorCoordinate)
        if (points.isEmpty() || glide.mapTouched) return
        // Use the same camera handoff as regular route previews. Leave existing transitions to
        // the active renderer, especially when MapLibre is suspended behind the Mapbox surface.
        runCatching { frame(points, bottomFraction, top, flat = true, marginZoom = 0.30, duration = 440) }
            .onFailure { android.util.Log.w("KiteTransit", "Could not fit transit route", it) }
    }

    fun expandResultGroup(points: List<LatLng>, zoom: Double, inGuidance: Boolean) {
        if (points.isEmpty()) return
        if (inGuidance && stopSearch != null) mapNavigator?.following = false
        val center = MapCam.fitBoundsMath(points.minOf { it.lat }, points.minOf { it.lng },
            points.maxOf { it.lat }, points.maxOf { it.lng }, mapWidthDp, mapHeightDp, intArrayOf(24, 0, 24, 0)).center
        frame(listOf(center), bottomFraction = if (inGuidance) 0.32f else 0.36f,
            top = if (inGuidance) 168 else 138, flat = true,
            duration = if (settings.reducedMotion) 0 else 540, singlePointZoom = zoom)
    }

    fun frame(points: List<LatLng>, bottomFraction: Float = 0.45f, top: Int = 130, flat: Boolean = false,
              marginZoom: Double = 0.0, duration: Int = 360, singlePointZoom: Double? = null) {
        if (mapNavigator?.following == true) return
        val m = map ?: return
        val first = points.firstOrNull() ?: return
        // Showing a place or a route: stop following, or the next fix would pull the map away.
        browseFollowing = false
        val pitch = if (isGuiding || flat) 0.0 else browsePitch
        val topInset = top.coerceAtMost((mapHeightDp * 0.35f).toInt())
        val bottomInset = (mapHeightDp * bottomFraction + 20).toInt().coerceAtMost((mapHeightDp * 0.55f).toInt())
        if (points.all { it == first }) {
            MapCam.animate(m, CameraPosition.Builder().target(first.ml()).zoom(singlePointZoom ?: MapCam.zoomFor(1200.0, first.lat, mapWidthDp))
                .tilt(pitch).bearing(0.0).build(), padding = intArrayOf(0, topInset, 0, bottomInset), ms = duration, native = nativeCamera)
            return
        }
        val b = LatLngBounds.Builder().apply { points.forEach { include(it.ml()) } }.build()
        MapCam.fit(m, b, intArrayOf(40, topInset, 40, bottomInset), ms = duration, native = nativeCamera, pitch = pitch, marginZoom = marginZoom, widthDp = mapWidthDp, heightDp = mapHeightDp)
    }

    companion object {
        const val LOCATION_OFF_TEXT = "Location is off for Kite. Turn it on in Settings to get directions from where you are."
    }
}

data class RouteReplayFrame(val instruction: String, val progress: Float)

internal fun routeReplayDuration(distance: Double, driving: Boolean): Long {
    val scale = if (driving) 1_200.0 else 400.0
    return (8_000 + 4_300 * kotlin.math.ln1p(distance / scale)).toLong().coerceIn(8_000L, 22_000L)
}

data class TransitVehicleInfo(val tripId: String, val vehicle: TransitLeg.Vehicle, val line: String, val estimated: Boolean)

data class TransitStepPreview(
    val tripId: String, val leg: TransitLeg, val path: List<LatLng>, val stop: LatLng?,
    val plannerLegIndex: Int? = null,
)

data class StopCandidate(
    val place: Place,
    val ahead: Double?,
    val offset: Double,
    val routeMeters: Double? = null,
    val sameSide: Boolean = true,
    val onHighway: Boolean = false,
)
data class StopSearch(
    val query: String,
    val wasFollowing: Boolean,
    val loading: Boolean = true,
    val parking: Boolean = false,
    val results: List<StopCandidate> = emptyList(),
    val selected: StopCandidate? = null,
    val overview: Boolean = false,
    val onlyOpen: Boolean = false,
    val onHighwayOnly: Boolean = false,
    val sameSideOnly: Boolean = false,
    val detours: Map<String, Double> = emptyMap(),
    val fuelQuotes: Map<String, FuelPrices.Quote> = emptyMap(),
    val maxDetour: Int? = null,
    val detoursUnavailable: Boolean = false,
    val assistantSessionId: String? = null,
    val assistantFailed: Boolean = false,
    val reasons: Map<String, String> = emptyMap(),
    val id: String = java.util.UUID.randomUUID().toString(),
) {
    val visibleResults: List<StopCandidate> = results.filter { candidate ->
        val place = candidate.place
        val openOk = !onlyOpen || (!place.permanentlyClosed && (place.openNow == true || place.hours.singleOrNull()?.trim() == "24/7"))
        val highwayOk = !onHighwayOnly || candidate.onHighway
        val sideOk = !sameSideOnly || candidate.sameSide
        openOk && highwayOk && sideOk
    }
    val assisted: Boolean get() = assistantSessionId != null
    companion object { const val PINS = "kite-stop-candidates" }
}

/** Street View asked for from a place: where, and what to call it. */
data class StreetViewRequest(val name: String, val pano: StreetView.Panorama, val heading: Double)
data class StreetViewFrame(val at: LatLng, val heading: Int, val links: List<LatLng>)
