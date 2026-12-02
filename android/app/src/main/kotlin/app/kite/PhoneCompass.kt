package app.kite

import android.app.Activity
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.Surface
import app.kite.core.Geo
import kotlin.math.atan2
import kotlin.math.hypot

internal class PhoneCompass(private val activity: Activity, private val changed: (Double) -> Unit) : SensorEventListener {
    private val manager = activity.getSystemService(SensorManager::class.java)
    private val sensor = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: manager?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
    private val matrix = FloatArray(9)
    private val adjusted = FloatArray(9)
    private val gravity = FloatArray(3)
    private val magnetic = FloatArray(3)
    private var hasGravity = false
    private var hasMagnetic = false
    private var lastAt = 0L
    private var last = Double.NaN
    private var lastEmitted = Double.NaN
    private var cachedRotation = Surface.ROTATION_0
    private var rotationAt = 0L
    private var declination = 0f
    private var declinationAt = 0L
    private var sensorThread: android.os.HandlerThread? = null
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    fun start() {
        val sensors = manager ?: return
        stop()
        val thread = android.os.HandlerThread("kite-compass").also { it.start() }
        sensorThread = thread
        val handler = android.os.Handler(thread.looper)
        if (sensor != null && sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME, handler)) return
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, handler) }
        sensors.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, handler) }
    }
    fun stop() {
        manager?.unregisterListener(this)
        sensorThread?.quitSafely()
        sensorThread = null
        last = Double.NaN
        lastEmitted = Double.NaN
        hasGravity = false
        hasMagnetic = false
    }

    @Suppress("DEPRECATION")
    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                for (i in gravity.indices) gravity[i] = if (hasGravity) 0.8f * gravity[i] + 0.2f * event.values[i] else event.values[i]
                hasGravity = true
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                event.values.copyInto(magnetic, endIndex = 3)
                hasMagnetic = true
            }
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastAt < 16) return
        val dt = (now - lastAt).coerceIn(16L, 250L)
        lastAt = now
        if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR || event.sensor.type == Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR) {
            SensorManager.getRotationMatrixFromVector(matrix, event.values)
        } else if (!hasGravity || !hasMagnetic || !SensorManager.getRotationMatrix(matrix, null, gravity, magnetic)) return
        if (declinationAt == 0L || now - declinationAt > 60_000) {
            val pos = LocationService.last?.let { Triple(it.lat, it.lng, it.altitude) }
                ?: LocationService.mapStartPosition()?.let { Triple(it.lat, it.lng, 250.0) }
            pos?.let { (lat, lng, alt) ->
                declination = GeomagneticField(lat.toFloat(), lng.toFloat(), alt.toFloat(), System.currentTimeMillis()).declination
                declinationAt = now
            }
        }
        if (rotationAt == 0L || now - rotationAt > 1_000L) {
            cachedRotation = activity.windowManager.defaultDisplay.rotation
            rotationAt = now
        }
        val (x, y) = when (cachedRotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        if (!SensorManager.remapCoordinateSystem(matrix, x, y, adjusted)) return
        val azimuth = matrixAzimuth(adjusted) ?: return
        val heading = (azimuth + declination + 360) % 360
        // Smooth continuously on every sensor frame off the UI thread.
        val eased = if (last.isNaN()) heading else
            (last + NavGlide.shortestTurn(last, heading) * (1 - kotlin.math.exp(-dt / 38.0)) + 360) % 360
        last = eased
        if (lastEmitted.isNaN() || Geo.diff(lastEmitted, eased) >= 0.35) {
            lastEmitted = eased
            mainHandler.post { changed(eased) }
        }
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        /**
         * Resolves compass azimuth from a 3x3 row-major device-to-world ENU rotation matrix [r].
         *
         * Uses normalized horizontal top edge (`+Y = (r[1], r[4])`) while flat/handheld (immune to
         * sideways wrist roll around `+Y`) and smoothly transitions to normalized line-of-sight
         * (`-Z = (-r[2], -r[5])`) near vertical (`cos(pitch) < 0.38`, >~68 deg) so the cone never
         * flips by 180 deg or skews under magnitude mismatch.
         */
        internal fun matrixAzimuth(r: FloatArray): Double? {
            if (r.size < 9) return null
            val topE = r[1]
            val topN = r[4]
            val topLen = hypot(topE, topN)

            val backE = -r[2]
            val backN = -r[5]
            val backLen = hypot(backE, backN)

            val hasTop = topLen > 0.08f
            val hasBack = backLen > 0.08f
            if (!hasTop && !hasBack) return null

            val tE = if (hasTop) topE / topLen else 0f
            val tN = if (hasTop) topN / topLen else 0f
            val bE = if (hasBack) backE / backLen else tE
            val bN = if (hasBack) backN / backLen else tN

            val blend = when {
                !hasTop -> 1f
                !hasBack -> 0f
                else -> ((0.38f - topLen) / 0.22f).coerceIn(0f, 1f)
            }
            val east = tE * (1f - blend) + bE * blend
            val north = tN * (1f - blend) + bN * blend
            if (hypot(east, north) < 0.0001f) return null
            return Math.toDegrees(atan2(east.toDouble(), north.toDouble()))
        }

        internal fun displayAzimuth(topEast: Float, topNorth: Float, faceEast: Float, faceNorth: Float): Double? {
            // The top edge defines heading when flat. Near vertical, use the viewing direction
            // through the back of the phone so the top edge does not flip the compass by 180°.
            val top = hypot(topEast, topNorth)
            val blend = ((0.49f - top) / 0.30f).coerceIn(0f, 1f)
            val east = topEast * (1 - blend) + faceEast * blend
            val north = topNorth * (1 - blend) + faceNorth * blend
            if (hypot(east, north) < 0.0001f) return null
            return Math.toDegrees(atan2(east.toDouble(), north.toDouble()))
        }
    }
}
