package app.kite.core

import kotlin.test.*

class NavZoomTests {
    private val mph30 = 13.4
    private val mph70 = 31.3

    @Test fun normalBetweenTurns() {
        val v = NavZoom.view(mph30, 850.0, ManeuverType.TURN_LEFT, true)
        assertTrue(v.across in 640.0..700.0)
        assertEquals(50.0, v.pitch, 1.5)
    }
    @Test fun pullsBackOnLongStretch() {
        val v = NavZoom.view(mph70, 5000.0, ManeuverType.RAMP_LEFT, true)
        assertTrue(v.across in 1350.0..1460.0)
        assertEquals(55.0, v.pitch)
    }
    @Test fun zoomsInSmoothlyEarlierBeforeTurn() {
        val early = NavZoom.view(mph30, 520.0, ManeuverType.TURN_LEFT, true)
        val mid = NavZoom.view(mph30, 260.0, ManeuverType.TURN_LEFT, true)
        val close = NavZoom.view(mph30, 50.0, ManeuverType.TURN_LEFT, true)
        assertTrue(early.across > mid.across && mid.across > close.across)
        assertEquals(190.0, close.across, 0.1)
        assertEquals(35.0, close.pitch)
    }
    @Test fun motorwayExitStaysFurtherOut() {
        val v = NavZoom.view(mph70, 50.0, ManeuverType.RAMP_LEFT, true)
        assertEquals(mph70 * 9.2, v.across, 0.1)
    }
    @Test fun noCloseInForStraightOrArrive() {
        assertEquals(50.0, NavZoom.view(mph30, 100.0, ManeuverType.STRAIGHT, true).pitch)
        assertEquals(50.0, NavZoom.view(mph30, 100.0, ManeuverType.ARRIVE, true).pitch)
    }
    @Test fun roundaboutStaysClose() {
        assertEquals(230.0, NavZoom.view(mph30, 50.0, ManeuverType.ROUNDABOUT, true).across, 0.1)
        val before = NavZoom.view(mph30, 350.1, ManeuverType.ROUNDABOUT, true).across
        val after = NavZoom.view(mph30, 349.9, ManeuverType.ROUNDABOUT, true).across
        assertTrue(before > after)
        assertEquals(before, after, 1.0)
    }
    @Test fun walking() {
        assertEquals(NavZoom.View(265.0, 50.0), NavZoom.view(1.4, 50.0, ManeuverType.TURN_LEFT, false))
    }

    @Test fun zoomSettingAndLook() {
        val v = NavZoom.View(700.0, 50.0)
        assertEquals(350.0, v.applying(MapZoom.CLOSEST, MapLook.TILTED).across, 0.1)
        assertEquals(434.0, v.applying(MapZoom.CLOSER, MapLook.TILTED).across, 0.1)
        assertEquals(546.0, v.applying(MapZoom.NORMAL, MapLook.TILTED).across, 0.1)
        assertEquals(875.0, v.applying(MapZoom.WIDER, MapLook.TILTED).across, 0.1)
        assertEquals(0.0, v.applying(MapZoom.NORMAL, MapLook.FLAT).pitch, 0.0)
        assertEquals(0.0, v.applying(MapZoom.NORMAL, MapLook.NORTH).pitch, 0.0)
        assertEquals(MapLook.FLAT, MapLook.TILTED.next)
        assertEquals(MapLook.NORTH, MapLook.FLAT.next)
        assertEquals(MapLook.TILTED, MapLook.NORTH.next)
        assertEquals(MapZoom.NORMAL, MapZoom.of(null))
        assertEquals(MapZoom.CLOSEST, MapZoom.of("closest"))
        assertEquals(MapLook.NORTH, MapLook.of("north"))
    }

    @Test fun nextLimitDrop() {
        val r = Route(TravelMode.DRIVE, emptyList(), 5000.0, 300.0, null, null, mutableListOf(), source = "osm",
            speedLimits = listOf(SpeedLimit(0.0, 96.6), SpeedLimit(1000.0, 48.3), SpeedLimit(2000.0, null),
                SpeedLimit(3000.0, 32.2), SpeedLimit(4000.0, 64.4)))
        assertEquals(48.3, r.nextLimitDrop(700.0, 400.0)?.kmh)
        assertNull(r.nextLimitDrop(100.0, 400.0))
        assertNull(r.nextLimitDrop(1800.0, 400.0))
        assertNull(r.nextLimitDrop(2800.0, 400.0))
        assertNull(r.nextLimitDrop(3800.0, 400.0))
        assertEquals(469.5, NavZoom.limitHeadsUp(31.3), 0.1)
        assertEquals(200.0, NavZoom.limitHeadsUp(5.0), 0.0)
    }

    @Test fun postedEndOfLimitSurvivesMergingAndKnownIncreasesAreShown() {
        val posted = listOf(SpeedLimit(0.0, 50.0), SpeedLimit(50.0, 80.0), SpeedLimit(100.0, null, unrestricted = true))
        val merged = RoadSpeedLimits.merge(posted, listOf(SpeedLimit(0.0, 100.0)))
        val route = Route(TravelMode.DRIVE, emptyList(), 200.0, 12.0, null, null, mutableListOf(), speedLimits = merged, source = "osm")
        assertEquals(80.0, route.nextSpeedChange(25.0, 60.0)?.kmh)
        assertTrue(route.nextSpeedChange(75.0, 50.0)?.unrestricted == true)
        assertEquals(null, route.speedLimit(110.0))
    }
}
