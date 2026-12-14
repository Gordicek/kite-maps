package app.kite.core

import kotlin.test.*

class GuidancePreviewTests {
    @Test fun hubPreservesPlatformIdsAndSeparatesUnrelatedOrDistantStops() {
        val tram = Place("transit:tram", "Olomouc,hl.nádr.", LatLng(49.59, 17.28), "osm", category = "tram stop")
        val train = tram.copy(id = "transit:rail", name = "Hlavní nádraží", category = "railway station",
            location = LatLng(49.5903, 17.281))
        val remote = train.copy(id = "transit:remote", location = LatLng(50.0, 14.0))
        val other = tram.copy(id = "transit:other", name = "Pošta")
        val hubs = TransitMapStop.hubs(listOf(tram, train, remote, other))
        assertEquals(3, hubs.size)
        assertEquals(listOf(train.id, tram.id), hubs.first().map { it.id })
    }

    @Test fun staticMapKeepsBusesAndTramsSharingOneStreet() {
        val data = """{"routes":[{"mode":"BUS","transitRoutes":[{"shortName":"12"}]},
            {"mode":"TRAM","transitRoutes":[{"shortName":"7"}]}],
            "polylines":[{"polyline":{"points":"??gEgE","precision":5},"routeIndexes":[0,1]}]}"""
        val lines = Transitous.parseLines(data.toByteArray())
        assertEquals(setOf("BUS", "TRAM"), lines.map { it.mode }.toSet())
        assertEquals(setOf("12", "7"), lines.flatMap { it.names }.toSet())
    }

    @Test fun inactiveOrRemovedCamerasDoNotAlert() {
        assertTrue(Overpass.notWorking(mapOf("status" to "removed")))
        assertTrue(Overpass.notWorking(mapOf("decommissioned" to "yes")))
        assertFalse(Overpass.notWorking(mapOf("highway" to "speed_camera")))
    }

    private val a = LatLng(49.59, 17.25)
    private val b = LatLng(49.591, 17.25)
    private val c = LatLng(49.591, 17.252)

    @Test fun sharedLineKeepsLocalVehiclesAndAddsMissingCoach() {
        fun bus(id: String, line: String, point: LatLng) =
            ObehyVehicle(id, point, null, 0L, line, "BUS", null, null, null, null, null)
        val local = listOf(bus("one", "22", a), bus("two", "22", b))
        val global = listOf(bus("echo", "Bus 022", c), bus("flix", "FLIX 190", a))
        assertEquals(local + global.last(), SmartTransit.vehicles(local, global))
        assertEquals(global, SmartTransit.vehicles(emptyList(), global))
    }

    @Test fun railAndBusWithSameNumberAreDifferentLines() {
        fun line(id: String, mode: String) = Transitous.MapLine(id, mode, "#222222", listOf(a,b), "7")
        val local = line("local", "TRAM")
        val extra = line("coach", "COACH")
        assertEquals(listOf(local, extra), SmartTransit.lines(listOf(local), listOf(line("echo", "TRAM"), extra)))
    }

    @Test fun congestionBehindDriverAndDuplicateSpansDoNotIncreaseDelay() {
        val span = TrafficSpan(3, 500.0, 1500.0)
        assertEquals(130.0, LiveTraffic.delayEstimate(listOf(span, span), 1000.0), 0.1)
        assertEquals(0.0, LiveTraffic.delayEstimate(listOf(span), 2200.0))
        assertEquals(0.0, LiveTraffic.delayEstimate(listOf(TrafficSpan(1, 0.0, 5000.0))))
    }

    @Test fun fillMissingHopsWithoutDuplicatingReverseDirection() {
        val hop = Transitous.MapLine("1", "BUS", "#101010", listOf(a,b), "42")
        val missing = hop.copy(id = "2", points = listOf(b,c))
        val echo = hop.copy(id = "3", points = listOf(b,a))
        assertEquals(listOf(hop, missing), SmartTransit.lines(listOf(hop), listOf(echo, missing)))
        assertEquals(TransitLeg.Vehicle.TRAIN, TransitLeg.Vehicle.of("TRAIN"))
    }

    @Test fun liveJamChangesPreviewWithoutDoubleCountingOrMutatingQuote() {
        val route = Route(TravelMode.DRIVE, listOf(a,b,c), 260.0, 60.0, null, null, mutableListOf(), source = "valhalla")
        val jam = LiveTrafficSegment("one", listOf(a,b), 3, delaySeconds = 120)
        val result = LiveTraffic.preview(route, listOf(jam, jam.copy(id = "two")))
        assertEquals(180.0, result.durationSeconds, 0.5)
        assertEquals(route.id, result.id)
        assertEquals(1, result.trafficSpans.size)
        assertEquals(60.0, route.durationSeconds)
        assertEquals(200.0, LiveTraffic.preview(route.copy(trafficSeconds = 200.0), listOf(jam)).durationSeconds)
        assertEquals(route, LiveTraffic.preview(route, listOf(jam.copy(points = listOf(b,a)))))
    }

    @Test fun walkingStepsUseGeometryAndKeepOriginalTurnList() {
        val len = a.distanceTo(b)
        val steps = mutableListOf(
            Maneuver(ManeuverType.DEPART, "Continue", a, 0.0, 40.0),
            Maneuver(ManeuverType.STRAIGHT, "Continue", a, 40.0, len - 40),
            Maneuver(ManeuverType.STRAIGHT, "Continue", b, len, b.distanceTo(c), "Tržní"),
            Maneuver(ManeuverType.ARRIVE, "Arrive", c, len + b.distanceTo(c), 0.0))
        val route = Route(TravelMode.WALK, listOf(a,b,c), len + b.distanceTo(c), 150.0, null, null, steps, source = "osm")
        val shown = route.walkingSteps()
        assertEquals(listOf(ManeuverType.DEPART, ManeuverType.TURN_RIGHT, ManeuverType.ARRIVE), shown.map { it.type })
        assertEquals(len, shown.first().distanceMeters, 0.01)
        assertTrue(shown[1].instruction.contains("Tržní"))
        assertEquals(40.0, steps.first().distanceMeters)
    }

    @Test fun recyclingInBothLanguages() {
        assertEquals("recycling", OutdoorData.kind("Tříděný odpad"))
        assertEquals("recycling", OutdoorData.kind("Recycling"))
    }
}
