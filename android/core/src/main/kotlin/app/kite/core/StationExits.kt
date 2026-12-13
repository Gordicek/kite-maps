package app.kite.core

import kotlin.math.roundToInt

/**
 * Publit-inspired station entrances, underpasses & boarding car advisor using OpenStreetMap Overpass data.
 */
object StationExits {
    enum class Kind { SUBWAY_ENTRANCE, STATION_ENTRANCE, UNDERPASS, ELEVATOR }

    data class ExitPoint(
        val id: String,
        val name: String,
        val ref: String?,
        val kind: Kind,
        val location: LatLng,
        val wheelchair: Boolean,
        val elevator: Boolean,
        val distanceMeters: Int,
    )

    enum class BoardingPosition(val en: String, val cs: String) {
        FRONT("Front car", "Přední vůz"),
        MIDDLE("Middle car", "Střední vůz"),
        BACK("Back car", "Zadní vůz"),
    }

    enum class TransferConfidence(val en: String, val cs: String) {
        COMFORTABLE("Comfortable transfer", "Pohodlný přestup"),
        TIGHT("Tight transfer", "Těsný přestup"),
        RISKY("At risk", "Rizikový přestup"),
    }

    data class ExitAdvice(
        val boarding: BoardingPosition,
        val exitName: String?,
        val walkMeters: Int,
    )

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, List<ExitPoint>>(48, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<ExitPoint>>?): Boolean = size > 48
    }

    suspend fun near(at: LatLng, radiusMeters: Int = 240): List<ExitPoint> {
        val key = "${(at.lat * 1500).roundToInt()}:${(at.lng * 1500).roundToInt()}:$radiusMeters"
        synchronized(cacheLock) { cache[key] }?.let { return it }

        val query = """
            [out:json][timeout:10];
            (
              node["railway"="subway_entrance"](around:$radiusMeters,${at.lat},${at.lng});
              node["railway"="train_station_entrance"](around:$radiusMeters,${at.lat},${at.lng});
              node["public_transport"="entrance"](around:$radiusMeters,${at.lat},${at.lng});
              node["highway"="elevator"](around:${(radiusMeters * 0.8).roundToInt()},${at.lat},${at.lng});
              way["tunnel"="yes"]["highway"~"footway|steps|pedestrian"](around:${(radiusMeters * 0.75).roundToInt()},${at.lat},${at.lng});
            );
            out center tags 28;
        """.trimIndent()

        val body = Overpass.queryLocal(query) ?: return emptyList()

        val root = Json.obj(body) ?: return emptyList()
        val elements = root["elements"].asMaps().orEmpty()
        val seen = HashSet<String>()
        val items = mutableListOf<ExitPoint>()
        for (el in elements) {
            val tags = el["tags"].asMap().orEmpty()
            val lat = el["lat"].num() ?: el["center"].asMap()?.get("lat").num() ?: continue
            val lon = el["lon"].num() ?: el["center"].asMap()?.get("lon").num() ?: continue
            val loc = LatLng(lat, lon)
            val dist = at.distanceTo(loc).roundToInt()
            val ref = (tags["ref"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            val rawName = (tags["name"] as? String)?.trim()?.takeIf { it.isNotBlank() }
                ?: (tags["description"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            val kind = when {
                tags["highway"] == "elevator" -> Kind.ELEVATOR
                tags["railway"] == "subway_entrance" -> Kind.SUBWAY_ENTRANCE
                tags["railway"] == "train_station_entrance" || tags["public_transport"] == "entrance" -> Kind.STATION_ENTRANCE
                else -> Kind.UNDERPASS
            }
            val label = when {
                rawName != null && ref != null && !rawName.contains(ref, ignoreCase = true) -> "$ref · $rawName"
                rawName != null -> rawName
                ref != null -> "Exit $ref"
                kind == Kind.ELEVATOR -> "Elevator"
                kind == Kind.UNDERPASS -> "Underpass"
                else -> "Entrance"
            }
            val dedupeKey = "${kind.name}:${ref ?: label}:${dist / 12}"
            if (!seen.add(dedupeKey)) continue
            val wheelchair = tags["wheelchair"] == "yes" || kind == Kind.ELEVATOR
            val elevator = kind == Kind.ELEVATOR || tags["elevator"] == "yes" || tags["conveying"] == "yes"
            items += ExitPoint(
                id = "${el["type"]}:${el["id"]}",
                name = label,
                ref = ref,
                kind = kind,
                location = loc,
                wheelchair = wheelchair,
                elevator = elevator,
                distanceMeters = dist,
            )
        }
        val sorted = items.sortedWith(compareBy<ExitPoint>({ it.kind == Kind.UNDERPASS }, { it.distanceMeters })).take(12)
        synchronized(cacheLock) { cache[key] = sorted }
        return sorted
    }

    /**
     * Estimates whether to board at the front, middle, or back of a metro/train/tram based on
     * approach bearing into the alighting stop and the direction toward the next leg / exit.
     */
    fun boardingAdvice(leg: TransitLeg, nextTarget: LatLng?): ExitAdvice? {
        if (leg.isWalk || nextTarget == null) return null
        val path = leg.path
        if (path.size < 2) return null
        val end = path.last()
        val prev = path[path.lastIndex - 1]
        if (prev.distanceTo(end) < 10.0) return null
        val arrivalBearing = Geo.bearing(prev, end)
        val exitBearing = Geo.bearing(end, nextTarget)
        val diff = Geo.diff(arrivalBearing, exitBearing)
        val pos = when {
            diff <= 58.0 -> BoardingPosition.FRONT
            diff >= 122.0 -> BoardingPosition.BACK
            else -> BoardingPosition.MIDDLE
        }
        return ExitAdvice(pos, null, end.distanceTo(nextTarget).roundToInt())
    }

    fun transferConfidence(transferSeconds: Long): TransferConfidence = when {
        transferSeconds < 120L -> TransferConfidence.RISKY
        transferSeconds < 270L -> TransferConfidence.TIGHT
        else -> TransferConfidence.COMFORTABLE
    }
}
