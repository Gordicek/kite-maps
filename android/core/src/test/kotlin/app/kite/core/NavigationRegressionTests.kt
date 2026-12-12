package app.kite.core

import kotlin.test.*

class NavigationRegressionTests {
    @Test fun czechExitSurvivesMarkupAndNestedTurnAttributes() {
        val step = DirectionsParser.parseStep("""<step maneuver="ROUNDABOUT_RIGHT" meters = "84">Na kruhovém objezdu použijte <b>3.</b>&nbsp;výjezd na <road>Pražská</road></step>""")
        assertEquals(3, step.exit)
        assertEquals(84.0, step.distanceMeters)
        assertEquals("Pražská", step.road)
        val turn = DirectionsParser.parseStep("""<step maneuver="TURN"><turn side = "RIGHT">right</turn></step>""")
        assertEquals(ManeuverType.TURN_RIGHT, turn.type)
    }

    @Test fun graphicAndFoldedStepsUseTheExitNumber() {
        val step = DirectionsParser.parseStep("<step meters='83'>Pokračujte druhým výjezdem</step>", "dir-tt-roundabout-right")
        assertEquals(2, step.exit)
        val data = Json.parse("""[0,"",[500,"500 m"],[10,"10 s"],[[2,["Take the "]],[2,["4th exit"]]]]""") as List<*>
        assertEquals(4, DirectionsParser.foldedStep(data, "dir-tt dir-tt-roundabout-right")?.exit)
        assertEquals(5, DirectionsParser.parseStep("<step maneuver='ROUNDABOUT' exit_number='5'>Continue</step>").exit)
    }

    @Test fun noInferredExitFromRoadOrDistanceOrOrdinaryRamp() {
        assertNull(DirectionsParser.exitNumber("Za 300 m pokračujte na silnici 46"))
        assertNull(DirectionsParser.exitNumber("Take exit 273"))
        assertNull(DirectionsParser.exitNumber("Take the 0th exit"))
        assertNull(DirectionsParser.parseStep("<step maneuver='OFF_RAMP'>Take exit 7</step>").exit)
    }

    @Test fun fastestIndexTracksTheDisplayedRowWithoutReorderingProviderData() {
        fun trip(t: Double, end: Long?) = TransitTrip(null, end, t, 0, emptyList())
        val trips = listOf(trip(900.0, 1000), trip(600.0, null), trip(600.0, 800))
        assertEquals(2, trips.fastestTripIndex())
        assertSame(trips.sortedWith(fastestTransitOrder).first(), trips[trips.fastestTripIndex()])
        assertEquals(0, emptyList<TransitTrip>().fastestTripIndex())
    }

    @Test fun cityResultComesBeforePersonalMatchesAndRetainsProviderId() {
        val city = Place("city", "Praha", LatLng(50.08,14.42), "osm")
        val saved = city.copy(id = "saved", source = "shortcut")
        val flat = saved.copy(id = "flat", name = "Byt Praha")
        assertEquals(listOf(city, flat), PlaceSearch.suggestionsWithHistory(listOf(city), listOf(flat, saved)))
        assertEquals(listOf(saved), PlaceSearch.suggestionsWithHistory(emptyList(), listOf(saved)))
    }

    @Test fun nearbyBusinessDoesNotHideCityWhenSearchingFromAnotherRegion() {
        val center = LatLng(49.595, 17.251)
        val business = Place("cafe", "Kavárna Praha", center, "google", category = "Cafe")
        val city = Place("city", "Praha", LatLng(50.08,14.42), "osm", category = "City")
        assertEquals(listOf(city), PlaceSearch.forMap("praha", center, 1500.0, listOf(business, city)))
    }

    @Test fun signalLanesFollowTheApproachDirection() {
        val at = LatLng(49.002, 17.0)
        val line = listOf(LatLng(49.0, 17.0), at, LatLng(49.004, 17.0))
        val road = Overpass.ControlWay(line, 0, turnLanesForward = "left|through", turnLanesBackward = "through|right")
        val signal = Overpass.RoadsideNode(Overpass.ControlKind.SIGNAL, at, roads = listOf(road))
        fun valid(path: List<LatLng>) = Overpass.projectSignalLanes(listOf(signal), path).single().lanes.map { it.valid }
        assertEquals(listOf(false, true), valid(line))
        assertEquals(listOf(true, false), valid(line.reversed()))
        val unmarked = signal.copy(roads = listOf(road.copy(turnLanesForward = "left|none")))
        assertTrue(Overpass.projectSignalLanes(listOf(unmarked), line).isEmpty())
    }
}
