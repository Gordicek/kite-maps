package app.kite

import android.net.Uri
import app.kite.core.*
import java.util.UUID

data class SavedOuting(val departure: Long, val durationMinutes: Int, val visitMinutes: List<Int>)

/** An editable itinerary. The rendered routes are requested again when it is opened. */
data class SavedPlan(
    val name: String,
    val points: List<Place>,
    val mode: TravelMode,
    val transit: Boolean = false,
    val id: String = UUID.randomUUID().toString(),
    val transitDeparture: Long? = null,
    val transitLines: List<String> = emptyList(),
    val reminderAt: Long? = null,
    val offlineTrip: TransitTrip? = null,
    val outing: SavedOuting? = null,
) {
    fun toMap() = buildMap<String, Any?> {
        put("id", id)
        put("name", name)
        put("points", points.map(PlaceCodec::toMap))
        put("mode", mode.name)
        put("transit", transit)
        put("transitDeparture", transitDeparture)
        put("transitLines", transitLines)
        put("reminderAt", reminderAt)
        offlineTrip?.let { put("offlineTrip", encodeTrip(it)) }
        outing?.let { put("outing", mapOf("departure" to it.departure, "durationMinutes" to it.durationMinutes, "visits" to it.visitMinutes)) }
    }
    fun shareText(): String {
        fun coords(p: Place) = "${p.location.lat.plain()},${p.location.lng.plain()}"
        val builder = Uri.parse("https://www.google.com/maps/dir/").buildUpon()
            .appendQueryParameter("api", "1")
            .appendQueryParameter("origin", coords(points.first()))
            .appendQueryParameter("destination", coords(points.last()))
            .appendQueryParameter("travelmode", if (transit) "transit" else when (mode) {
                TravelMode.DRIVE -> "driving"
                TravelMode.BIKE -> "bicycling"
                TravelMode.WALK -> "walking"
            })
        val via = points.drop(1).dropLast(1)
        if (via.isNotEmpty()) builder.appendQueryParameter("waypoints", via.joinToString("|", transform = ::coords))
        val itinerary = points.mapIndexed { i, point -> "${i + 1}. ${point.name} (${coords(point)})" }
        return (listOf(name) + itinerary + builder.build().toString()).joinToString("\n")
    }

    companion object {
        private fun encodeCall(c: TransitCall) = mapOf(
            "stopId" to c.stopId,
            "name" to c.name,
            "lat" to c.at.lat,
            "lng" to c.at.lng,
            "arrival" to c.arrival,
            "departure" to c.departure,
            "platform" to c.platform,
            "sequence" to c.sequence,
            "requestStop" to c.requestStop,
        )

        private fun decodeCall(m: Map<String, Any?>): TransitCall? {
            val name = m["name"] as? String ?: return null
            val lat = (m["lat"] as? Number)?.toDouble() ?: return null
            val lng = (m["lng"] as? Number)?.toDouble() ?: return null
            return TransitCall(
                stopId = m["stopId"] as? String,
                name = name,
                at = LatLng(lat, lng),
                arrival = (m["arrival"] as? Number)?.toLong(),
                departure = (m["departure"] as? Number)?.toLong(),
                platform = m["platform"] as? String,
                sequence = m["sequence"].int(),
                requestStop = m["requestStop"] == true,
            )
        }

        private fun encodeTrip(t: TransitTrip) = mapOf(
            "provider" to t.provider.wire,
            "itineraryId" to t.itineraryId,
            "depart" to t.depart,
            "arrive" to t.arrive,
            "durationSeconds" to t.durationSeconds,
            "transfers" to t.transfers,
            "legs" to t.legs.map { l ->
                mapOf(
                    "isWalk" to l.isWalk,
                    "mode" to l.mode,
                    "line" to l.line,
                    "color" to l.color,
                    "textColor" to l.textColor,
                    "headsign" to l.headsign,
                    "fromName" to l.fromName,
                    "toName" to l.toName,
                    "depart" to l.depart,
                    "arrive" to l.arrive,
                    "durationSeconds" to l.durationSeconds,
                    "distanceMeters" to l.distanceMeters,
                    "stops" to l.stops,
                    "path" to l.path.map { listOf(it.lat, it.lng) },
                    "calls" to l.calls.map(::encodeCall),
                    "tripId" to l.tripId,
                    "provider" to l.provider.wire,
                    "obehyTripId" to l.obehyTripId,
                    "obehyServiceDate" to l.obehyServiceDate,
                    "obehyRouteId" to l.obehyRouteId,
                    "continuesFromPrevious" to l.continuesFromPrevious,
                )
            },
        )

        private fun decodeTrip(m: Map<String, Any?>): TransitTrip? {
            val legsRaw = m["legs"].asMaps() ?: return null
            val provider = TransitProviderId.entries.firstOrNull { it.wire == m["provider"] } ?: TransitProviderId.OFFLINE
            val legs = legsRaw.mapNotNull { lm ->
                val mode = lm["mode"] as? String ?: return@mapNotNull null
                val path = lm["path"].asList().orEmpty().mapNotNull { pt ->
                    val coords = pt.asList() ?: return@mapNotNull null
                    val la = (coords.getOrNull(0) as? Number)?.toDouble() ?: return@mapNotNull null
                    val lo = (coords.getOrNull(1) as? Number)?.toDouble() ?: return@mapNotNull null
                    LatLng(la, lo)
                }
                TransitLeg(
                    isWalk = lm["isWalk"] == true,
                    mode = mode,
                    line = lm["line"] as? String ?: "",
                    color = (lm["color"] as? Number)?.toLong(),
                    textColor = (lm["textColor"] as? Number)?.toLong(),
                    headsign = lm["headsign"] as? String,
                    fromName = lm["fromName"] as? String ?: "",
                    toName = lm["toName"] as? String ?: "",
                    depart = (lm["depart"] as? Number)?.toLong(),
                    arrive = (lm["arrive"] as? Number)?.toLong(),
                    durationSeconds = (lm["durationSeconds"] as? Number)?.toDouble() ?: 0.0,
                    distanceMeters = (lm["distanceMeters"] as? Number)?.toDouble() ?: 0.0,
                    stops = (lm["stops"] as? Number)?.toInt() ?: 0,
                    path = path,
                    calls = lm["calls"].asMaps().orEmpty().mapNotNull(::decodeCall),
                    tripId = lm["tripId"] as? String,
                    provider = TransitProviderId.entries.firstOrNull { it.wire == lm["provider"] } ?: provider,
                    obehyTripId = lm["obehyTripId"] as? String,
                    obehyServiceDate = lm["obehyServiceDate"] as? String,
                    obehyRouteId = lm["obehyRouteId"] as? String,
                    continuesFromPrevious = lm["continuesFromPrevious"] == true,
                )
            }
            if (legs.isEmpty()) return null
            return TransitTrip(
                depart = (m["depart"] as? Number)?.toLong(),
                arrive = (m["arrive"] as? Number)?.toLong(),
                durationSeconds = (m["durationSeconds"] as? Number)?.toDouble() ?: 0.0,
                transfers = (m["transfers"] as? Number)?.toInt() ?: 0,
                legs = legs,
                provider = provider,
                itineraryId = m["itineraryId"] as? String,
            )
        }

        fun fromMap(m: Map<String, Any?>): SavedPlan? {
            val name = m["name"] as? String ?: return null
            val points = m["points"].asMaps()?.mapNotNull(PlaceCodec::fromMap).orEmpty()
            val id = m["id"] as? String ?: return null
            if (points.size < 2 || points.size != m["points"].asList()?.size) return null
            val mode = TravelMode.entries.firstOrNull { it.name == m["mode"] } ?: TravelMode.DRIVE
            return SavedPlan(name, points, mode, transit = m["transit"] == true, id = id,
                transitDeparture = (m["transitDeparture"] as? Number)?.toLong(),
                transitLines = m["transitLines"].asList().orEmpty().filterIsInstance<String>(),
                reminderAt = (m["reminderAt"] as? Number)?.toLong(),
                offlineTrip = m["offlineTrip"]?.asMap()?.let(::decodeTrip),
                outing = m["outing"].asMap()?.let { data ->
                    val departure = data["departure"].long() ?: return@let null
                    val duration = data["durationMinutes"].int() ?: return@let null
                    SavedOuting(departure, duration, data["visits"].asList().orEmpty().mapNotNull { it.int() })
                })
        }
    }
}

internal fun TransitTrip.savedLineKeys(): List<String> = rides.map { "${it.mode}:${it.line}" }

data class PlaceFolder(
    val name: String,
    val members: Set<String> = emptySet(),
    val id: String = UUID.randomUUID().toString(),
    val colorHex: String = "#0F9D58",
    val showOnMap: Boolean = true,
    val icon: String? = null,
) {
    fun toMap() = mapOf(
        "id" to id,
        "name" to name,
        "members" to members.toList(),
        "colorHex" to colorHex,
        "showOnMap" to showOnMap,
        "icon" to icon,
    )
    companion object {
        val palette = listOf(
            "#0F9D58", "#1A73E8", "#E37400", "#D93025",
            "#7C3AED", "#0891B2", "#DB2777", "#475569",
        )
        fun spriteId(colorHex: String): String =
            "mine-folder-${colorHex.removePrefix("#").lowercase(java.util.Locale.ROOT)}"
        fun fromMap(m: Map<String, Any?>): PlaceFolder? {
            return PlaceFolder(
                name = m["name"] as? String ?: return null,
                members = m["members"].asList().orEmpty().filterIsInstance<String>().toSet(),
                id = m["id"] as? String ?: return null,
                colorHex = (m["colorHex"] as? String)?.takeIf(MapPalette::isColor) ?: "#0F9D58",
                showOnMap = (m["showOnMap"] as? Boolean) ?: true,
                icon = SavedGlyph.find(m["icon"] as? String)?.name,
            )
        }
    }
}
