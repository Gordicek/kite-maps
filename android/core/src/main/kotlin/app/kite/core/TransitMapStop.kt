package app.kite.core

import app.kite.core.TransitLeg.Vehicle

object TransitMapStop {
    internal const val PLATFORM_PREFIX = "transit:"
    internal const val STATION_PREFIX = "transit-station:"
    private val punctuation = Regex("[^\\p{L}\\p{N}]+")
    private val mainStation = Regex("\\bhl (?:n|nadr)\\b")

    fun nameKey(name: String): String = Place.fold(name).replace(punctuation, " ")
        .trim().replace(mainStation, "hlavni nadrazi")

    // A hub is represented by a real platform, never the centroid between tracks.
    // Keep distinct IDs so timetable queries and boarding directions use the correct feed.
    fun hubs(places: List<Place>): List<List<Place>> {
        val hubs = mutableListOf<MutableList<Place>>()
        val byName = mutableMapOf<String, MutableList<MutableList<Place>>>()
        for (place in places) {
            val name = nameKey(place.name)
            val key = if (name.endsWith("hlavni nadrazi")) "hlavni nadrazi" else name
            val groups = byName.getOrPut(key) { mutableListOf() }
            val radius = if (key == "hlavni nadrazi" || key.endsWith("hauptbahnhof")) 390 else 125
            val match = groups.firstOrNull { key.isNotBlank() && it.first().location.distanceTo(place.location) <= radius }
            if (match != null) match.add(place) else {
                val group = mutableListOf(place)
                groups.add(group)
                hubs.add(group)
            }
        }
        return hubs.map { group ->
            group.sortedWith(compareBy<Place> { when (vehicle(it)) {
                Vehicle.TRAIN -> 0
                Vehicle.METRO -> 1
                Vehicle.TRAM -> 2
                else -> 3
            } }.thenBy { it.id })
        }
    }

    fun forCall(id: String?, name: String?, at: LatLng, mode: String?, provider: TransitProviderId = TransitProviderId.TRANSITOUS): Place? {
        val label = name?.takeIf { it.isNotBlank() } ?: return null
        val cable = TransitColors.isCable(mode, null)
        val vehicle = mode?.let(Vehicle::of)
        return Place(id?.let { "$PLATFORM_PREFIX$it" } ?: "map-stop:${at.lat},${at.lng}",
            label, at, provider.wire, category = if (cable) "cable car station" else vehicle?.let(::category) ?: "Transit stop")
    }

    fun category(vehicle: Vehicle): String = when (vehicle) {
        Vehicle.BUS -> "bus stop"
        Vehicle.TROLLEYBUS -> "trolleybus stop"
        Vehicle.TRAIN -> "railway station"
        Vehicle.METRO -> "subway station"
        Vehicle.TRAM -> "tram stop"
        Vehicle.FERRY -> "ferry terminal"
        else -> "Transit stop"
    }

    private val generic = setOf("station", "halt", "stop", "transit", "terminal", "public transport",
        "transit stop", "transit station", "zastavka", "nadrazi")

    fun vehicle(place: Place): Vehicle? {
        val category = nameKey(place.category.orEmpty())
        val explicitPlatform = place.id.startsWith(PLATFORM_PREFIX) || place.id.startsWith(STATION_PREFIX)
        if (explicitPlatform && category == "transit stop") return null
        val words = category.split(' ').toSet()
        val name = nameKey(place.name).takeIf { category in generic || place.id.startsWith("mapbox-stop:") }.orEmpty()
        val hasCable = TransitColors.isCable(null, category)
        val hasTram = !hasCable && (words.any { it in setOf("tram", "tramvaj", "streetcar") } || "light rail" in category || "rail light" in category)
        val hasBus = words.any { it in setOf("bus", "coach", "trolleybus", "autobus") } || "autobusove nadrazi" in name
        val hasMetro = words.any { it in setOf("subway", "metro", "underground") }
        val hasFerry = words.any { it in setOf("ferry", "trajekt") }
        val hasTrain = words.any { it in setOf("rail", "railway", "train", "vlak", "zeleznicni") } ||
            "hlavni nadrazi" in name || "zeleznicni" in name
        val count = listOf(hasCable, hasTram, hasBus, hasMetro, hasFerry, hasTrain).count { it }
        // Mixed multimodal stop or generic map pin: do not lock to a single mode filter.
        if (count > 1) return null
        return when {
            hasCable -> Vehicle.TRAM
            hasTram -> Vehicle.TRAM
            hasMetro -> Vehicle.METRO
            hasFerry -> Vehicle.FERRY
            hasTrain -> Vehicle.TRAIN
            // Google/Mapbox often label Czech combined or tram stops generically as "bus stop";
            // only lock bus when it's an explicit Transitous platform.
            "trolleybus" in words -> Vehicle.TROLLEYBUS
            hasBus && explicitPlatform -> Vehicle.BUS
            hasBus -> Vehicle.BUS
            else -> null
        }
    }

    fun isStop(place: Place): Boolean {
        if (place.id.startsWith(PLATFORM_PREFIX) || place.id.startsWith(STATION_PREFIX) || place.id.startsWith("mapbox-stop:")) return true
        val category = nameKey(place.category.orEmpty())
        if (category.contains("gas station") || category.contains("charging") ||
            category.contains("petrol") || category.contains("police") || category.contains("airport")) return false
        return vehicle(place) != null || category in generic
    }

    internal fun isStation(place: Place): Boolean {
        if (place.id.startsWith(STATION_PREFIX)) return true
        if (place.id.startsWith(PLATFORM_PREFIX)) return false
        val kind = vehicle(place)
        val category = nameKey(place.category.orEmpty())
        return (kind == Vehicle.TRAIN || kind == Vehicle.METRO) &&
            "platform" !in category && "entrance" !in category
    }
}
