package app.kite

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RouteReplayTests {
    @Test fun keepsShortRehearsalsReadableAndCapsLongOnes() {
        val short = routeReplayDuration(250.0, driving = true)
        assertTrue(short >= 8_000L)
        assertTrue(routeReplayDuration(8_000.0, driving = true) > short)
        assertEquals(22_000L, routeReplayDuration(128_000.0, driving = true))
        assertEquals(22_000L, routeReplayDuration(20_000.0, driving = false))
    }
}
