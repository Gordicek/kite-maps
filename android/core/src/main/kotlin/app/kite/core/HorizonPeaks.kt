package app.kite.core

import java.util.Locale
import kotlin.math.atan2

object HorizonPeaks {
    const val RANGE_METERS = 45_000
    data class Summit(val id: Long, val name: String, val at: LatLng, val elevation: Double?)
    data class Landmark(val summit: Summit, val meters: Double, val bearing: Double, val angle: Double?, val screened: Boolean)

    suspend fun find(origin: LatLng, locale: String): List<Summit>? {
        val around = String.format(Locale.ROOT, "%d,%.5f,%.5f", RANGE_METERS, origin.lat, origin.lng)
        val query = """[out:json][timeout:9];node["natural"="peak"]["name"](around:$around);out 2000;"""
        return Overpass.queryLocal(query)?.let { parse(it, locale) }
    }

    internal fun parse(data: ByteArray, locale: String): List<Summit> =
        Json.obj(data)?.get("elements").asMaps().orEmpty().mapNotNull { item ->
            val tags = item["tags"].asMap().orEmpty()
            val name = (tags["name:${locale.substringBefore('-')}"] ?: tags["name"]) as? String ?: return@mapNotNull null
            val lat = item["lat"].num()?.takeIf { it in -90.0..90.0 } ?: return@mapNotNull null
            val lng = item["lon"].num()?.takeIf { it in -180.0..180.0 } ?: return@mapNotNull null
            val id = item["id"].long() ?: return@mapNotNull null
            val elevation = (tags["ele"] as? String)?.trim()?.removeSuffix(" m")?.replace(',', '.')?.toDoubleOrNull()
                ?.takeIf { it in -500.0..9_000.0 }
            Summit(id, name.take(120), LatLng(lat, lng), elevation)
        }.distinctBy { it.id }

    fun relativeBearing(bearing: Double, heading: Double): Double = ((bearing - heading + 540) % 360) - 180

    internal fun angle(observer: Double, target: Double, distance: Double): Double {
        val curvature = distance * distance / (2 * 7_300_000.0)
        return Math.toDegrees(atan2(target - observer - curvature, distance))
    }

    fun landmark(origin: LatLng, height: Double?, summit: Summit, terrain: List<Pair<Double, Double?>>): Landmark {
        val distance = origin.distanceTo(summit.at)
        val angle = if (height == null || summit.elevation == null) null else angle(height, summit.elevation, distance)
        val screened = if (height == null || angle == null) false else terrain.any { (meters, elevation) ->
            elevation != null && angle(height, elevation, meters) > angle + 0.18
        }
        return Landmark(summit, distance, Geo.bearing(origin, summit.at), angle, screened)
    }
}
