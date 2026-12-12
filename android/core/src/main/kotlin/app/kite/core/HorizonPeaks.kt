package app.kite.core

import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlin.math.*

object HorizonPeaks {
    const val RANGE_METERS = 45_000
    data class Summit(val id: Long, val name: String, val at: LatLng, val elevation: Double?)
    data class Landmark(val summit: Summit, val meters: Double, val bearing: Double, val angle: Double?, val screened: Boolean)

    suspend fun find(origin: LatLng, locale: String, onNearby: suspend (List<Summit>) -> Unit = {}): List<Summit>? = coroutineScope {
        val wide = async { fetch(origin, RANGE_METERS.toDouble(), locale) }
        val close = async { delay(1_200); fetch(origin, 15_000.0, locale) }
        try {
            val (received, wideFirst) = select {
                wide.onAwait { it to true }
                close.onAwait { it to false }
            }
            when {
                wideFirst -> received?.takeIf { it.isNotEmpty() } ?: close.await() ?: received
                received.isNullOrEmpty() -> wide.await() ?: received
                else -> {
                    onNearby(received)
                    wide.await()?.takeIf { it.isNotEmpty() } ?: received
                }
            }
        } finally {
            wide.cancel()
            close.cancel()
        }
    }

    private suspend fun fetch(origin: LatLng, radius: Double, locale: String): List<Summit>? {
        val box = OutdoorData.bounds(origin, radius)
        val bounds = String.format(Locale.ROOT, "%.5f,%.5f,%.5f,%.5f", box.s, box.w, box.n, box.e)
        val query = """[out:json][timeout:10];node["natural"="peak"]["name"]($bounds);out body 3500;"""
        val response = Overpass.queryLocal(query) ?: return null
        return parse(response, locale).filter { origin.distanceTo(it.at) <= radius }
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

    fun angle(observer: Double, target: Double, distance: Double): Double {
        val curvature = distance * distance / (2 * 7_300_000.0)
        return Math.toDegrees(atan2(target - observer - curvature, distance))
    }

    /** Camera basis in east/north/up coordinates. The optical axis points away from the screen. */
    data class Pose(val matrix: List<Double>, val declination: Double)
    data class ViewPoint(val x: Double, val y: Double)

    fun project(bearing: Double, elevation: Double, pose: Pose, horizontalTangent: Double, verticalTangent: Double): ViewPoint? {
        val m = pose.matrix
        val b = Math.toRadians(bearing - pose.declination)
        val a = Math.toRadians(elevation)
        val e = sin(b) * cos(a)
        val n = cos(b) * cos(a)
        val u = sin(a)
        val forward = -(m[2] * e + m[5] * n + m[8] * u)
        if (forward < .12) return null
        val across = (m[0] * e + m[3] * n + m[6] * u) / forward
        val up = (m[1] * e + m[4] * n + m[7] * u) / forward
        return ViewPoint((1 + across / horizontalTangent) / 2, (1 - up / verticalTangent) / 2)
    }

    /** Choose distinct skyline bearings, with a bias towards peaks clearly above the local horizon. */
    fun skyline(landmarks: List<Landmark>): List<Landmark> {
        val ranked = landmarks.filter { !it.screened && (it.angle ?: -90.0) >= 0.18 }
            .sortedByDescending { (it.angle ?: 0.0).coerceAtMost(8.0) + (it.summit.elevation ?: 0.0) / 1400.0 }
        val visible = mutableListOf<Landmark>()
        for (peak in ranked) {
            if (visible.none { kotlin.math.abs(relativeBearing(it.bearing, peak.bearing)) < 7.0 }) visible += peak
            if (visible.size == 24) break
        }
        return visible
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
