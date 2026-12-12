package app.kite.core

import kotlin.test.*

class GuidancePreviewTests {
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
