package app.kite.core

import kotlin.test.*

class RouteOverlayTest {
    private val line = (0..10).map { LatLng(49.0 + it * 0.001, 17.0) }
    private val route = Route(TravelMode.DRIVE, line, 1112.0, 120.0, null, null, mutableListOf(), source = "valhalla")
    private val observed = route.copy(source = "mapbox", trafficSeconds = 189.0,
        trafficSpans = listOf(TrafficSpan(3, 150.0, 560.0)))

    @Test fun sameRoadAddsDelayWithoutChangingTheRequestedEngine() {
        val segments = LiveTraffic.roadMeasurements(observed)
        val result = LiveTraffic.preview(route, segments)
        assertEquals("valhalla", result.source)
        assertEquals(3, result.trafficSpans.single().level)
        assertTrue(result.durationSeconds > route.durationSeconds)
        assertEquals(result, LiveTraffic.preview(route, segments + segments))
        assertEquals(route, LiveTraffic.preview(route, segments.map { it.copy(points = it.points.reversed()) }))
    }

    @Test fun strongestColorWinsAndLiveEtaRemainsIntact() {
        val primary = observed.copy(trafficSpans = listOf(TrafficSpan(2, 0.0, 880.0)))
        val result = LiveTraffic.preview(primary, LiveTraffic.roadMeasurements(observed))
        assertEquals(listOf(2, 3, 2), result.trafficSpans.map { it.level })
        assertEquals(primary.trafficSeconds, result.trafficSeconds)
    }

    @Test fun raisedCrossingsKeepBothAlerts() {
        for (kind in listOf("cushion", "raised_crossing", "speed_table", "rumble_strip")) {
            val data = """{"elements":[{"type":"node","id":212,"lat":49.0,"lon":17.0,
                "tags":{"highway":"crossing","traffic_calming":"$kind"}}]}"""
            val found = Overpass.parseRoadControls(data.toByteArray()).map { it.kind }.toSet()
            assertEquals(setOf(Overpass.ControlKind.CROSSING, Overpass.ControlKind.BUMP), found)
        }
    }
}
