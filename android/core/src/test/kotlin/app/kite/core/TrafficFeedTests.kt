package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Waze's jam feed, and how jams end up on a route: only where they really are, charged once. */
class TrafficFeedTests {
    /** The shape of Waze's live feed: jam polylines with a level, a speed, a delay and a street. */
    private val feed = """
        {"alerts":[],"jams":[
          {"id":1,"uuid":"j-1","level":3,"speedKMH":14,"delay":240,"street":"Wilsonova","roadType":3,
           "line":[{"x":14.0,"y":50.0},{"x":14.0,"y":50.005},{"x":14.0,"y":50.01}]},
          {"id":2,"uuid":"j-2","level":5,"speedKMH":2,"delay":90,"street":"Dlážděná",
           "line":[{"x":14.02,"y":50.03},{"x":14.021,"y":50.031}]},
          {"id":3,"level":1,"speed":8.3,"line":[{"x":14.05,"y":50.05},{"x":14.051,"y":50.051}]},
          {"id":4,"level":2,"line":[{"x":14.1,"y":50.1}]},
          {"id":5,"level":4,"line":[{"x":14.0,"y":50.06},{"x":14.0,"y":50.061}]}
        ]}
    """.trimIndent()

    @Test fun jamsAreReadWithTheirLevelSpeedAndDelay() {
        val jams = assertNotNull(Waze.parseJams(feed.toByteArray()))
        assertEquals(4, jams.size, "a jam with a single point is no polyline")
        assertEquals(listOf(2, 3, 1, 3), jams.map { it.level }, "Waze's 1..5 scale becomes slow, heavy, standstill")
        assertEquals("Wilsonova · +4 min · 14 km/h", jams[0].description)
        assertEquals(240, jams[0].delaySeconds)
        assertEquals(14.0, jams[0].speedKmh)
        assertEquals("Wilsonova", jams[0].road)
        assertEquals("waze-jam-j-1", jams[0].id)
        assertEquals(3, jams[0].points.size)
        assertEquals(LatLng(50.005, 14.0), jams[0].points[1])
        assertEquals(29.88, jams[2].speedKmh!!, 0.001, "speed in m/s becomes km/h")
        assertEquals("29 km/h", jams[2].description)
        assertEquals(null, jams[3].road)
        assertTrue(jams.all { it.source == TrafficProvider.WAZE_JAMS })
    }

    @Test fun aFeedWithoutJamsIsAnAnswerNotAFailure() {
        assertEquals(emptyList(), Waze.parseJams("""{"alerts":[{"type":"JAM"}],"jams":[]}""".toByteArray()))
        assertEquals(null, Waze.parseJams("<!doctype html><title>403</title>403 Forbidden".toByteArray()))
    }

    @Test fun jamRequestsAskForTrafficTooAndFollowTheContinent() {
        val u = Waze.url(50.02, 14.32, 50.12, 14.52, includeTraffic = true)
        assertTrue(u.endsWith("&env=row&types=alerts,traffic"), u)
        assertEquals("na", Waze.env(LatLng(40.7, -74.0)))
        assertEquals("il", Waze.env(LatLng(32.08, 34.78)))
        assertEquals("row", Waze.env(LatLng(50.08, 14.43)))
    }

    // A straight street, 1.11 km south to north, as the route.
    private fun lat(meters: Double) = 50.0 + meters / 111_195.0
    private val street = listOf(LatLng(lat(0.0), 14.0), LatLng(lat(555.0), 14.0), LatLng(lat(1110.0), 14.0))
    private fun along(from: Double, to: Double) = listOf(LatLng(lat(from), 14.0), LatLng(lat(to), 14.0))
    private fun jam(from: Double, to: Double, level: Int = 2, delay: Int? = null, id: String = "j") =
        LiveTrafficSegment(id, along(from, to), level, delaySeconds = delay)
    private fun route(trafficSeconds: Double? = null, source: String = "valhalla") =
        Route(TravelMode.DRIVE, street, 1112.0, 80.0, trafficSeconds, null, mutableListOf(), source = source)

    private fun assertSpan(expected: TrafficSpan, actual: TrafficSpan, tolerance: Double = 3.0) {
        assertEquals(expected.level, actual.level)
        assertEquals(expected.startMeters, actual.startMeters, tolerance)
        assertEquals(expected.lengthMeters, actual.lengthMeters, tolerance)
    }

    @Test fun aJamOnTheRouteIsPlacedWhereItIs() {
        val spans = LiveTraffic.projectToRoute(listOf(jam(200.0, 420.0, level = 3)), street)
        assertEquals(1, spans.size)
        assertSpan(TrafficSpan(3, 200.0, 220.0), spans[0])
    }

    @Test fun theOppositeDirectionAndTheOtherCarriagewayAreNotTheRoute() {
        // The same street, drawn against the direction of travel.
        assertEquals(emptyList(), LiveTraffic.projectToRoute(listOf(jam(420.0, 200.0)), street))
        // The southbound carriageway of a dual carriageway, 18 m to the east.
        val east = 14.0 + 18.0 / 71_600.0
        val other = LiveTrafficSegment("other", listOf(LatLng(lat(700.0), east), LatLng(lat(400.0), east)), 3)
        assertEquals(emptyList(), LiveTraffic.projectToRoute(listOf(other), street))
        // The same carriageway in the direction of travel is.
        assertEquals(1, LiveTraffic.projectToRoute(listOf(other.copy(points = other.points.reversed())), street).size)
    }

    @Test fun aCrossingStreetIsNotPaintedOnTheRoute() {
        // One piece right across the route, and the same street in short pieces, mostly within tolerance.
        fun crossing(dxFrom: Double, dxTo: Double) = LiveTrafficSegment("cross",
            listOf(LatLng(lat(555.0), 14.0 + dxFrom / 71_600.0), LatLng(lat(555.0), 14.0 + dxTo / 71_600.0)), 3)
        assertEquals(emptyList(), LiveTraffic.projectToRoute(listOf(crossing(-100.0, 100.0)), street))
        val pieces = listOf(crossing(-40.0, -10.0), crossing(-10.0, 10.0), crossing(10.0, 40.0))
        assertEquals(emptyList(), LiveTraffic.projectToRoute(pieces, street))
        // A road forking off at a steep angle, close to the route for its first metres.
        val fork = LiveTrafficSegment("fork", listOf(LatLng(lat(300.0), 14.0), LatLng(lat(320.0), 14.0 + 35.0 / 71_600.0)), 3)
        assertEquals(emptyList(), LiveTraffic.projectToRoute(listOf(fork), street))
    }

    @Test fun aJamTouchingTheRouteTwiceStaysTwoSpans() {
        // One polyline: on the route, away through the blocks, back on the route.
        val away = listOf(
            LatLng(lat(100.0), 14.0), LatLng(lat(200.0), 14.0), LatLng(lat(400.0), 14.0 + 215.0 / 71_600.0),
            LatLng(lat(500.0), 14.0 + 215.0 / 71_600.0), LatLng(lat(700.0), 14.0), LatLng(lat(800.0), 14.0))
        val spans = LiveTraffic.projectToRoute(listOf(LiveTrafficSegment("loop", away, 2)), street)
        assertEquals(2, spans.size, "the road between the two touches is not jammed: $spans")
        assertSpan(TrafficSpan(2, 100.0, 100.0), spans[0])
        assertSpan(TrafficSpan(2, 700.0, 100.0), spans[1])
        // A little sideways jog inside one polyline is skipped and does not split the jam.
        val jog = LiveTrafficSegment("jog", listOf(
            LatLng(lat(100.0), 14.0), LatLng(lat(200.0), 14.0), LatLng(lat(200.0), 14.0 + 2.0 / 71_600.0),
            LatLng(lat(230.0), 14.0), LatLng(lat(330.0), 14.0)), 2)
        val one = LiveTraffic.projectToRoute(listOf(jog), street)
        assertEquals(1, one.size, "$one")
        assertSpan(TrafficSpan(2, 100.0, 230.0), one[0])
        // Two jams of their own stay two, even close together.
        assertEquals(2, LiveTraffic.projectToRoute(listOf(jam(100.0, 200.0), jam(230.0, 330.0, id = "k")), street).size)
    }

    @Test fun overlappingJamsKeepTheWorstLevelAndAreChargedOnce() {
        val slow = jam(200.0, 400.0, level = 1, delay = 60, id = "slow")
        val stopped = jam(300.0, 500.0, level = 3, delay = 120, id = "stopped")
        val spans = LiveTraffic.projectToRoute(listOf(slow, stopped), street)
        assertEquals(2, spans.size, "$spans")
        assertSpan(TrafficSpan(1, 200.0, 100.0), spans[0])
        assertSpan(TrafficSpan(3, 300.0, 200.0), spans[1])
        // 100 m slow + 200 m stopped; the shared 100 m costs the worse of the two, not both.
        val preview = LiveTraffic.preview(route(), listOf(slow, stopped, slow.copy(id = "echo")))
        assertEquals(80.0 + 30.0 + 60.0 + 60.0, preview.durationSeconds, 1.0)
    }

    @Test fun theFeedNeverAddsToATimeTheRouterAlreadyCountedTrafficIn() {
        val base = route(trafficSeconds = 300.0, source = "google")
        val jam = jam(200.0, 400.0, level = 3, delay = 400)
        val google = LiveTraffic.preview(base, listOf(jam))
        assertEquals(300.0, google.durationSeconds, "Google's own traffic is in its time already")
        assertEquals(80.0, google.typicalSeconds)
        assertEquals(1, google.trafficSpans.size, "the jam is still painted where it is")
        // A router without traffic (OSRM, Valhalla, offline) takes the feed's estimate.
        assertEquals(480.0, LiveTraffic.preview(route(), listOf(jam)).durationSeconds, 1.0)
        assertEquals(480.0, LiveTraffic.preview(route(source = "osm"), listOf(jam)).durationSeconds, 1.0)
        assertEquals(300.0, base.durationSeconds, "the quote itself is not touched")
        assertEquals(base, LiveTraffic.preview(base, listOf()), "no jam, no change")
        assertEquals(base, LiveTraffic.preview(base, listOf(jam.copy(points = along(400.0, 200.0)))), "a jam against the route changes nothing")
    }

    @Test fun theRouteIsColouredInPiecesThatDoNotOverlap() {
        val traffic = listOf(TrafficSpan(1, 200.0, 100.0), TrafficSpan(3, 300.0, 200.0))
        val ranges = RouteTrafficPaint.ranges(100.0, 1000.0, traffic)
        assertEquals(listOf(
            RouteTrafficPaint.Segment(100.0, 200.0, 0), RouteTrafficPaint.Segment(200.0, 300.0, 1),
            RouteTrafficPaint.Segment(300.0, 500.0, 3), RouteTrafficPaint.Segment(500.0, 1000.0, 0)), ranges)
        assertEquals(emptyList(), RouteTrafficPaint.ranges(500.0, 500.0, traffic))
        // A jam running past the drawn part of the route is cut at its end, not lost.
        assertEquals(listOf(RouteTrafficPaint.Segment(900.0, 950.0, 0), RouteTrafficPaint.Segment(950.0, 1000.0, 2)),
            RouteTrafficPaint.ranges(900.0, 1000.0, listOf(TrafficSpan(2, 950.0, 400.0))))
    }

    @Test fun joinedStretchesOfOneJam() {
        val runs = LiveTraffic.runs(listOf(700.0 to 800.0, 100.0 to 200.0, 230.0 to 330.0, 900.0 to 915.0))
        assertEquals(listOf(100.0 to 330.0, 700.0 to 800.0), runs)
    }
}
