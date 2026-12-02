package app.kite

import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompassHeadingTests {
    private fun normAngle(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0
    private fun angleDiff(a: Double, b: Double): Double {
        val d = kotlin.math.abs(normAngle(a) - normAngle(b))
        return if (d > 180.0) 360.0 - d else d
    }

    /** Builds a 3x3 row-major device-to-ENU rotation matrix for facing [azimuthDeg], pitched [pitchDeg] up, rolled [rollYDeg] around +Y. */
    private fun rotationMatrix(azimuthDeg: Double, pitchDeg: Double, rollYDeg: Double = 0.0): FloatArray {
        val a = Math.toRadians(azimuthDeg)
        val p = Math.toRadians(pitchDeg)
        val r = Math.toRadians(rollYDeg)
        // Device basis when facing North (azimuth 0): X=East, Y=North, Z=Up; then roll around +Y, pitch around +X, yaw clockwise -azimuth around +Z.
        // Apply roll around device +Y:
        val x1 = floatArrayOf(cos(r).toFloat(), 0f, (-sin(r)).toFloat())
        val y1 = floatArrayOf(0f, 1f, 0f)
        val z1 = floatArrayOf(sin(r).toFloat(), 0f, cos(r).toFloat())
        fun pitchVec(v: FloatArray): FloatArray = floatArrayOf(
            v[0],
            (v[1] * cos(p) - v[2] * sin(p)).toFloat(),
            (v[1] * sin(p) + v[2] * cos(p)).toFloat(),
        )
        fun yawVec(v: FloatArray): FloatArray = floatArrayOf(
            (v[0] * cos(a) + v[1] * sin(a)).toFloat(),
            (-v[0] * sin(a) + v[1] * cos(a)).toFloat(),
            v[2],
        )
        val xW = yawVec(pitchVec(x1))
        val yW = yawVec(pitchVec(y1))
        val zW = yawVec(pitchVec(z1))
        return floatArrayOf(
            xW[0], yW[0], zW[0],
            xW[1], yW[1], zW[1],
            xW[2], yW[2], zW[2],
        )
    }

    @Test fun flatDeviceUsesItsTopEdge() {
        assertEquals(90.0, assertNotNull(PhoneCompass.displayAzimuth(1f, 0f, 0f, 0f)), 0.001)
        assertEquals(0.0, assertNotNull(PhoneCompass.displayAzimuth(0f, 1f, 0f, 0f)), 0.001)
    }

    @Test fun uprightDeviceUsesTheDirectionThroughTheBackOfThePhone() {
        assertEquals(-90.0, assertNotNull(PhoneCompass.displayAzimuth(0.02f, 0.01f, -1f, 0f)), 0.001)
        assertEquals(0.0, assertNotNull(PhoneCompass.displayAzimuth(0f, -0.02f, 0f, 1f)), 0.001)
        assertNull(PhoneCompass.displayAzimuth(0f, 0f, 0f, 0f))
    }

    @Test fun matrixAzimuthMatchesFacingDirectionAcrossFlatTiltedAndRolledPoses() {
        for (facing in listOf(0.0, 90.0, 180.0, 270.0, 42.0, 315.0)) {
            for (pitch in listOf(0.0, 45.0, 60.0, 88.0, 100.0)) {
                val heading = assertNotNull(PhoneCompass.matrixAzimuth(rotationMatrix(facing, pitch, 0.0)))
                assertTrue(angleDiff(heading, facing) < 0.1, "facing=$facing pitch=$pitch got=$heading")
            }
            // Handheld tilted 60 deg with 20 deg wrist roll around +Y must stay accurate (no +Y skew).
            val rolled = assertNotNull(PhoneCompass.matrixAzimuth(rotationMatrix(facing, 60.0, 20.0)))
            assertTrue(angleDiff(rolled, facing) < 0.1, "facing=$facing pitch=60 roll=20 got=$rolled")
        }
    }
}
