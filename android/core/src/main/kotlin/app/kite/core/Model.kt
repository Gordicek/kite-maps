package app.kite.core

import java.net.URLEncoder
import java.text.Normalizer
import java.util.UUID

data class BusyHour(val hour: Int, val percent: Int)
data class BusyDay(val dayOfWeek: Int, val hours: List<BusyHour>)

data class AboutSection(val title: String, val items: List<String>)

/** One place, as the place sheet shows it. Every field but name and location is optional:
 *  Google sends a different subset per business, and Photon sends almost none. */
data class Place(
    var id: String,
    var name: String,
    var location: LatLng,
    /** Where the place came from: "google", "osm", "postcodes.io". */
    var source: String,
    var category: String? = null,
    var address: String? = null,
    var rating: Double? = null,
    var reviewCount: Int? = null,
    var priceText: String? = null,
    var priceLevel: Int? = null,
    var avgPricePerPerson: Int? = null,
    var website: String? = null,
    var phone: String? = null,
    var statusText: String? = null,
    var openNow: Boolean? = null,
    var permanentlyClosed: Boolean = false,
    var hours: List<String> = emptyList(),
    var photoUrls: List<String> = emptyList(),
    var featuredReview: String? = null,
    var editorialSummary: String? = null,
    var about: List<AboutSection> = emptyList(),
    var featureId: String? = null,
    var placeId: String? = null,
    var distanceMeters: Double? = null,
    var streetViewHint: StreetView.Hint? = null,
    var fuelPrice: String? = null,
    var fuelStation: Boolean = false,
    var popularTimes: List<BusyDay> = emptyList(),
    val savedIcon: String? = null,
    val wikidataId: String? = null,
    val wikipediaTag: String? = null,
    val wikipediaPageId: Long? = null,
    val wikipediaLanguage: String? = null,
    val transitModes: Set<TransitLeg.Vehicle> = emptySet(),
) {
    /** The same nearby named feature across map and search providers. */
    fun matchesNearby(other: Place): Boolean {
        if (id == other.id) return true
        val a = fold(name.trim())
        val b = fold(other.name.trim())
        if (a.isEmpty() || a != b) return false
        return location.distanceTo(other.location) <= 150
    }

    /** Same search result from different providers, or a duplicate feature at the same entrance. */
    fun sameResult(other: Place): Boolean {
        if (id == other.id || !featureId.isNullOrBlank() && featureId == other.featureId) return true
        if (!matchesNearby(other)) return false
        val distance = location.distanceTo(other.location)
        if (distance <= 25) return true
        val addr = address?.trim()?.takeIf(String::isNotBlank)?.let(::fold)
        return distance <= 85 && addr != null && addr == other.address?.trim()?.let(::fold) &&
            (source != other.source || placeId != null && placeId == other.placeId)
    }

    val priceSymbols: String?
        get() = priceLevel?.coerceIn(1, 4)?.let { "$".repeat(it) }

    val priceSortValue: Double?
        get() = avgPricePerPerson?.toDouble() ?: priceLevel?.let { it * 250.0 }

    /** A Google Maps link for the place, for sharing and for opening it in Google Maps. */
    val shareUrl: String
        get() {
            placeId?.let {
                return "https://www.google.com/maps/search/?api=1&query=" + enc(name) + "&query_place_id=" + enc(it)
            }
            return "https://www.google.com/maps/search/?api=1&query=${location.lat.plain()},${location.lng.plain()}"
        }

    companion object {
        private val COMBINING_MARKS = Regex("\\p{Mn}+")

        fun fold(s: String): String {
            var ascii = true
            for (i in 0 until s.length) {
                if (s[i].code >= 128) { ascii = false; break }
            }
            if (ascii) return s.lowercase(java.util.Locale.ROOT)
            return Normalizer.normalize(s, Normalizer.Form.NFD).replace(COMBINING_MARKS, "").lowercase(java.util.Locale.ROOT)
        }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }
}

enum class RouteEngine(val label: String) {
    AUTO("Automatic"), OPENSTREETMAP("OpenStreetMap · OSRM"), VALHALLA("Valhalla (OpenStreetMap)"), GOOGLE("Google Maps"), MAPBOX("Mapbox"),
}

/** Source for live traffic congestion overlay and route traffic updates. */
enum class TrafficProvider(val label: String) {
    DEFAULT("Default (Google / Mapbox)"),
    DATEX_II("Open Data / DATEX II"),
    WAZE_JAMS("Waze Live Jams"),
}

/** A live congestion or closure polyline segment from an external traffic provider (DATEX II or Waze Live Jams). */
data class LiveTrafficSegment(
    val id: String,
    val points: List<LatLng>,
    /** 1 = moderate/slow, 2 = heavy, 3 = standstill / closure. */
    val level: Int,
    val speedKmh: Double? = null,
    val delaySeconds: Int? = null,
    val road: String? = null,
    val description: String? = null,
    val source: TrafficProvider = TrafficProvider.WAZE_JAMS,
)

enum class TravelMode(val raw: Int, val label: String, val osrmBackend: String, val osrmProfile: String) {
    DRIVE(0, "Drive", "routed-car", "driving"),
    BIKE(1, "Bike", "routed-bike", "bike"),
    WALK(2, "Walk", "routed-foot", "foot"),
}

enum class ManeuverType {
    DEPART, ARRIVE, STRAIGHT,
    TURN_LEFT, TURN_RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT, SHARP_LEFT, SHARP_RIGHT, UTURN,
    MERGE, RAMP_LEFT, RAMP_RIGHT, FORK_LEFT, FORK_RIGHT, KEEP_LEFT, KEEP_RIGHT,
    ROUNDABOUT, UNKNOWN,
}

/** One lane: where it goes ("left", "straight", "slight right"…) and whether it's a lane for this maneuver. */
data class Lane(val indications: List<String>, val valid: Boolean)

data class Maneuver(
    var type: ManeuverType,
    var instruction: String,
    /** Where on the route line the maneuver happens. */
    var location: LatLng,
    /** Meters from the route start to this maneuver, along the line. */
    var alongMeters: Double,
    /** Length of the step this maneuver starts. */
    var distanceMeters: Double,
    var road: String? = null,
    var laneHint: String? = null,
    /** The lanes on the way into this maneuver, left to right, when OpenStreetMap maps them. */
    var lanes: List<Lane> = emptyList(),
    /** Which exit to take at a roundabout. */
    var exit: Int? = null,
    /** The roundabout's real layout, for drawing it. */
    var roundabout: RoundaboutShape? = null,
    /** The point where the route leaves a roundabout, shown with that roundabout's picture. */
    var leavesRoundabout: Boolean = false,
    /** Only the road's name changes here: kept for the road name, never shown or said. */
    var silent: Boolean = false,
    /** A slip road Google names without saying which side it leaves on. */
    var sideUnknown: Boolean = false,
    /** Highway signpost destination text (e.g. "Brno, Prostějov"). */
    var signDestination: String? = null,
    /** Road numbers on the signpost (e.g. ["D35", "E462"]). */
    var signRefs: List<String> = emptyList(),
    /** Highway junction/exit number from the sign (e.g. "272", "37A"). */
    var exitCode: String? = null,
)

/** Lane choices at an intersection passed between spoken maneuvers. */
data class LaneApproach(val alongMeters: Double, val lanes: List<Lane>)

/** The posted limit from [startMeters] on, in km/h; null where it isn't mapped. */
data class SpeedLimit(val startMeters: Double, val kmh: Double?, val unrestricted: Boolean = false)

/** Merge independent coverage in priority order. Unknown stretches can be supplied by a lower priority source. */
object RoadSpeedLimits {
    fun merge(vararg sources: List<SpeedLimit>): List<SpeedLimit> {
        val active = sources.filter { it.isNotEmpty() }
        if (active.size <= 1) return active.firstOrNull().orEmpty()
        val indices = IntArray(active.size)
        val current = arrayOfNulls<SpeedLimit>(active.size)
        return buildList {
            for (boundary in active.flatMap { limits -> limits.map(SpeedLimit::startMeters) }.distinct().sorted()) {
                for (i in active.indices) {
                    val limits = active[i]
                    while (indices[i] < limits.size && limits[indices[i]].startMeters <= boundary) {
                        current[i] = limits[indices[i]++]
                    }
                }
                val limit = current.firstOrNull { it?.kmh != null || it?.unrestricted == true }
                val next = SpeedLimit(boundary, limit?.kmh, limit?.unrestricted == true)
                if (isEmpty() || last().kmh != next.kmh || last().unrestricted != next.unrestricted) add(next)
            }
        }
    }

    fun displayAlong(along: Double, speedMps: Double, fixAgeMillis: Long): Double =
        along + speedMps.coerceAtLeast(0.0) * fixAgeMillis.coerceIn(0L, 1_500L) / 1_000.0
}

/** A congested stretch of the route: level 1 slow, 2 heavy, 3 stopped. */
data class TrafficSpan(val level: Int, val startMeters: Double, val lengthMeters: Double)

data class Route(
    var mode: TravelMode,
    var polyline: List<LatLng>,
    var distanceMeters: Double,
    /** Seconds without traffic. */
    var typicalSeconds: Double,
    /** Seconds in current traffic, when the routing provider knows it. */
    var trafficSeconds: Double?,
    var summary: String?,
    var maneuvers: MutableList<Maneuver>,
    var trafficSpans: List<TrafficSpan> = emptyList(),
    /** Speed limits along the route, from OpenStreetMap. */
    var speedLimits: List<SpeedLimit> = emptyList(),
    /** "google", "osm" or "mapbox". */
    var source: String,
    /** False when Google left steps out (it folds long motorway stretches away), so the turns can't be placed. */
    var stepsComplete: Boolean = true,
    val id: String = UUID.randomUUID().toString(),
    val roadControls: List<Overpass.RoadControl> = emptyList(),
    val laneApproaches: List<LaneApproach> = emptyList(),
) {
    val durationSeconds: Double get() = trafficSeconds ?: typicalSeconds

    /** The limit at [meters] along the route. */
    fun speedLimit(meters: Double): Double? = speedLimits.lastOrNull { it.startMeters <= meters }?.kmh

    fun nextSpeedChange(meters: Double, within: Double): SpeedLimit? {
        val now = speedLimit(meters) ?: return null
        val next = speedLimits.firstOrNull { it.startMeters > meters } ?: return null
        val kmh = next.kmh
        return next.takeIf {
            it.startMeters - meters <= within && (it.unrestricted || kmh != null && kotlin.math.abs(kmh - now) >= 5)
        }
    }

    /**
     * The next lower limit within [within] meters ahead of [meters], for a heads-up before it starts.
     * Only a known drop from a known limit counts: an unmapped stretch, or a limit that goes up first,
     * shows nothing, so nothing is ever guessed. Drops of under 5 km/h (map noise) don't count either.
     * Same as the iPhone's.
     */
    fun nextLimitDrop(meters: Double, within: Double): SpeedLimit? {
        val now = speedLimit(meters) ?: return null
        val next = speedLimits.firstOrNull { it.startMeters > meters } ?: return null
        val kmh = next.kmh ?: return null
        return if (next.startMeters - meters <= within && kmh < now - 5) next else null
    }

    /** How much slower than usual: 0 green, 1 amber, 2 red. */
    val delayLevel: Int
        get() {
            val t = trafficSeconds ?: return 0
            if (typicalSeconds <= 0) return 0
            val r = t / typicalSeconds
            return if (r > 1.35) 2 else if (r > 1.12) 1 else 0
        }

    /** A copy whose steps can be changed without touching this one (Swift structs copy on assignment). */
    fun deep(): Route = copy(maneuvers = maneuvers.map { it.copy() }.toMutableList())
}

fun String.capitalizedFirst(): String = if (isEmpty()) this else substring(0, 1).uppercase() + substring(1)

fun String.nilIfBlank(): String? = if (isBlank()) null else this
