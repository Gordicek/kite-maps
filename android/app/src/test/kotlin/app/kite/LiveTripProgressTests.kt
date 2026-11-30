package app.kite

import app.kite.core.TrafficSpan
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.Test

class LiveTripProgressTests {
    @Test fun wholeRouteIncludesTrafficBehindAndAheadOfTheCar() {
        val trip = assertNotNull(LiveTripProgress.build("Home", 280.0, 720.0,
            listOf(TrafficSpan(2, 100.0, 220.0), TrafficSpan(3, 300.0, 100.0), TrafficSpan(1, 960.0, 200.0)),
            listOf(160.0, 465.0, 465.1, 1000.0, Double.NaN)))

        assertEquals(280, trip.position)
        assertEquals(listOf(0 to 100, 2 to 200, 3 to 100, 0 to 560, 1 to 40),
            trip.segments.map { it.trafficLevel to it.length })
        assertEquals(listOf(465), trip.stopsAhead)
    }

    @Test fun anUnmeasuredRouteStillShowsProgress() {
        val trip = assertNotNull(LiveTripProgress.build("Home", 112.4, 887.2, emptyList(), emptyList()))
        assertEquals(112, trip.position)
        assertEquals(listOf(LiveTripProgress.Segment(1000, 0)), trip.segments)
        assertNull(LiveTripProgress.build("Home", 0.0, Double.NaN, emptyList(), emptyList()))
    }
}
