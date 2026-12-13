package app.kite

import app.kite.core.LatLng
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import kotlin.math.*

fun LatLng.ml() = org.maplibre.android.geometry.LatLng(lat, lng)
fun org.maplibre.android.geometry.LatLng.kite() = LatLng(latitude, longitude)

/** Camera helpers: the iPhone app thinks in "meters across the screen"; MapLibre in zoom levels. */
object MapCam {
    /** The zoom at which [meters] fill [widthDp] of screen at latitude [lat]. */
    fun zoomFor(meters: Double, lat: Double, widthDp: Float): Double {
        val z = log2(40_075_016.686 * cos(lat * PI / 180) * widthDp / (512.0 * max(meters, 1.0)))
        return z.coerceIn(1.0, 21.5)
    }

    internal fun placeDuration(distanceMeters: Double, zoomDelta: Double): Int =
        when {
            distanceMeters >= 12_000.0 -> (760 + 65 * ln(1 + distanceMeters / 8_000.0) + 22 * abs(zoomDelta))
                .roundToInt().coerceIn(760, 1020)
            distanceMeters >= 1_500.0 -> (540 + 55 * ln(1 + distanceMeters / 2_000.0) + 24 * abs(zoomDelta))
                .roundToInt().coerceIn(540, 840)
            else -> (360 + 38 * ln(1 + distanceMeters.coerceAtLeast(0.0) / 350.0) + 24 * abs(zoomDelta))
                .roundToInt().coerceIn(360, 560)
        }

    private fun density() = KiteApp.app.resources.displayMetrics.density

    /** [padding] is left, top, right, bottom in dp. */
    fun animate(m: MapLibreMap, pos: CameraPosition, padding: IntArray? = null, ms: Int = 500,
                native: ((CameraPosition, Int) -> Boolean)? = null, keepPadding: Boolean = false) {
        val p = if (padding != null) {
            val d = density()
            CameraPosition.Builder(pos).padding(padding[0] * d.toDouble(), padding[1] * d.toDouble(), padding[2] * d.toDouble(), padding[3] * d.toDouble()).build()
        } else if (keepPadding) pos else CameraPosition.Builder(pos).padding(0.0, 0.0, 0.0, 0.0).build()
        if (native?.invoke(p, ms) == true) return
        if (ms <= 0) {
            m.moveCamera(CameraUpdateFactory.newCameraPosition(p))
            return
        }
        val from = m.cameraPosition.target?.kite()
        val to = p.target?.kite()
        val distMeters = if (from != null && to != null) from.distanceTo(to) else Double.MAX_VALUE
        // Use easeCamera for sheet/padding nudges and city-range hops so MapLibre doesn't run a hyperbolic
        // flyTo zoom-out/zoom-in curve that thrashes vector tiles while a Compose card is sliding open.
        if (padding != null || keepPadding || distMeters < 8_000.0) {
            m.easeCamera(CameraUpdateFactory.newCameraPosition(p), ms)
        } else {
            m.animateCamera(CameraUpdateFactory.newCameraPosition(p), ms)
        }
    }

    internal data class FitTarget(val center: LatLng, val zoom: Double)

    /** Pure Web Mercator bounds calculation — works reliably even when the MapLibre surface is hidden/GONE. */
    internal fun fitBoundsMath(
        south: Double,
        west: Double,
        north: Double,
        east: Double,
        widthDp: Float,
        heightDp: Float,
        paddingDp: IntArray,
        marginZoom: Double = 0.0,
    ): FitTarget {
        val clampedS = south.coerceIn(-85.0, 85.0)
        val clampedN = north.coerceIn(-85.0, 85.0)
        val loLat = min(clampedS, clampedN)
        val hiLat = max(clampedS, clampedN)
        val loLng = min(west, east)
        val hiLng = max(west, east)

        fun mercY(lat: Double): Double {
            val s = sin(Math.toRadians(lat.coerceIn(-85.0, 85.0)))
            return 0.5 - ln((1.0 + s) / (1.0 - s)) / (4.0 * PI)
        }
        val yLo = mercY(hiLat)
        val yHi = mercY(loLat)
        val midY = (yLo + yHi) * 0.5
        val centerLat = Math.toDegrees(atan(sinh((0.5 - midY) * 2.0 * PI)))
        val centerLng = (loLng + hiLng) * 0.5

        val padL = paddingDp.getOrElse(0) { 0 }
        val padT = paddingDp.getOrElse(1) { 0 }
        val padR = paddingDp.getOrElse(2) { 0 }
        val padB = paddingDp.getOrElse(3) { 0 }
        val usableW = (widthDp - padL - padR).coerceAtLeast(80f).toDouble()
        val usableH = (heightDp - padT - padB).coerceAtLeast(80f).toDouble()

        val dLng = max(0.0005, hiLng - loLng)
        val dY = max(1e-6, abs(yHi - yLo))
        val zLng = log2((usableW * 360.0) / (512.0 * dLng))
        val zLat = log2(usableH / (512.0 * dY))
        val zoom = (min(zLng, zLat) - marginZoom).coerceIn(1.5, 17.5)
        return FitTarget(LatLng(centerLat, centerLng), zoom)
    }

    fun fit(
        m: MapLibreMap,
        b: LatLngBounds,
        padding: IntArray,
        ms: Int = 600,
        native: ((CameraPosition, Int) -> Boolean)? = null,
        pitch: Double = 0.0,
        marginZoom: Double = 0.0,
        widthDp: Float = 0f,
        heightDp: Float = 0f,
    ) {
        val dm = KiteApp.app.resources.displayMetrics
        val wDp = if (widthDp > 0f) widthDp else dm.widthPixels / dm.density.coerceAtLeast(1f)
        val hDp = if (heightDp > 0f) heightDp else dm.heightPixels / dm.density.coerceAtLeast(1f)
        val fitted = fitBoundsMath(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast, wDp, hDp, padding, marginZoom)
        animate(
            m,
            CameraPosition.Builder().target(fitted.center.ml()).zoom(fitted.zoom).tilt(pitch).bearing(0.0).build(),
            padding = padding,
            ms = ms,
            native = native,
        )
    }
}
