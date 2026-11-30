package app.kite

import org.junit.Test
import kotlin.test.assertEquals

class ElevationProfileTests {
    @Test fun profileInterpolatesHeightAndKeepsGentleClimbs() {
        val profile = ElevationProfile.Result(listOf(210.0, 211.0, 212.0, 215.0, 213.0))
        assertEquals(211.5, profile.height(0.375f))
        assertEquals(5.0, profile.ascent)
        assertEquals(2.0, profile.descent)
        assertEquals(210.0, profile.min)
        assertEquals(215.0, profile.max)
    }

    @Test fun gradeUsesDistanceAndNeverExtrapolatesPastTheRoute() {
        val profile = ElevationProfile.Result(listOf(170.0, 180.0, 190.0))
        assertEquals(10, profile.grade(0f, 200.0))
        assertEquals(10, profile.grade(1f, 200.0))
        assertEquals(0, profile.grade(1f, 0.0))
    }
}
