package app.kite.core

import app.kite.core.TransitLeg.Vehicle
import kotlin.test.*

class TransitMapStopTests {
    private val point = LatLng(49.5924, 17.2780)

    @Test fun ordinaryRailMarkerResolvesTheRailStationEvenWithCloserBuses() {
        val place = Place("mapbox-stop:olomouc", "Olomouc hlavní nádraží", point, "mapbox", category = "rail")
        val streetBus = Transitous.Stop("street-bus", null, "Hlavní nádraží", point, setOf(Vehicle.BUS), 1.0)
        val train = Transitous.Stop("platform-2", "railway", "Olomouc hl. n.", LatLng(49.5925, 17.2785), setOf(Vehicle.TRAIN))
        assertEquals(train, Transitous.matchMapStop(place, listOf(streetBus, train)))
        assertNull(Transitous.matchMapStop(place, listOf(streetBus)))
        assertFalse(TransitMapStop.isStop(place.copy(id = "osm:cafe", category = "café")))
        assertFalse(TransitMapStop.isStop(place.copy(id = "osm:trail", category = "hiking trail")))
    }

    @Test fun stationBoardExcludesEquivalentStopsAndOtherVehicleTypes() {
        val fixture = """{"stopTimes":[
          {"mode":"REGIONAL_RAIL","routeShortName":"Os 1","place":{"stopId":"track2","parentId":"railway","departure":"2026-11-27T15:10:00Z"}},
          {"mode":"BUS","routeShortName":"Bus 1","place":{"stopId":"bus","parentId":"street","departure":"2026-11-27T15:12:00Z"}},
          {"mode":"TRAM","routeShortName":"Tram 1","place":{"stopId":"tram","parentId":"street","departure":"2026-11-27T15:14:00Z"}},
          {"mode":"BUS","routeShortName":"Replacement","place":{"stopId":"repl","parentId":"railway","departure":"2026-11-27T15:16:00Z"}},
          {"mode":"LONG_DISTANCE","routeShortName":"IC 2","place":{"stopId":"track3","parentId":"another","departure":"2026-11-27T15:18:00Z"}}
        ]}""".encodeToByteArray()
        assertEquals(listOf("Os 1"), Transitous.parseStopTimes(fixture, "Olomouc",
            exactStopId = "railway", vehicle = Vehicle.TRAIN).map { it.line })
        assertEquals(listOf("Tram 1"), Transitous.parseStopTimes(fixture, "",
            exactStopId = "tram", vehicle = Vehicle.TRAM).map { it.line })
        assertTrue(Transitous.parseStopTimes(fixture, "", exactStopId = "unmapped").isEmpty())
    }

    @Test fun oppositeRoadsidePinsKeepDifferentStopIdsUnderTheSameStation() {
        val opposite = LatLng(point.lat, point.lng + 0.00025)
        val east = Transitous.Stop("east", "square", "Náměstí", point, setOf(Vehicle.TRAM))
        val west = Transitous.Stop("west", "square", "Náměstí", opposite, setOf(Vehicle.TRAM))
        val marker = Place("osm:namesti", "Náměstí", point, "osm", category = "tram stop")
        val platforms = listOf(west, east)

        assertEquals(east, Transitous.matchMapStop(marker, platforms))
        assertEquals(west, Transitous.matchMapStop(marker.copy(location = opposite), platforms))
        assertNotEquals(east.asPlace().id, west.asPlace().id)
        assertEquals(east.asPlace(grouped = true).id, west.asPlace(grouped = true).id)
        assertFalse(TransitMapStop.isStation(east.asPlace()))
        assertTrue(TransitMapStop.isStation(east.asPlace(grouped = true)))
    }

    @Test fun aPlatformBoardIgnoresSiblingAndParentRowsEvenWithTheSameLine() {
        val fixture = """{"stopTimes":[
          {"mode":"TRAM","routeShortName":"4","headsign":"Centrum","place":{"stopId":"east","parentId":"square","departure":"2026-11-27T15:10:00Z"}},
          {"mode":"TRAM","routeShortName":"4","headsign":"Nádraží","place":{"stopId":"west","parentId":"square","departure":"2026-11-27T15:12:00Z"}},
          {"mode":"TRAM","routeShortName":"4","headsign":"Depo","place":{"stopId":"square","parentId":"outer","departure":"2026-11-27T15:15:00Z"}},
          {"mode":"TRAM","routeShortName":"4","headsign":"Dílny","place":{"stopId":"east-bay","parentId":"east","departure":"2026-11-27T15:16:00Z"}}
        ]}""".encodeToByteArray()

        assertEquals(listOf("Centrum"), Transitous.parseStopTimes(fixture,
            exactStopId = "east", includeChildStops = false).map { it.headsign })
        assertEquals(listOf("Nádraží"), Transitous.parseStopTimes(fixture,
            exactStopId = "west", includeChildStops = false).map { it.headsign })
        assertEquals(listOf("Centrum", "Nádraží", "Depo"), Transitous.parseStopTimes(fixture,
            exactStopId = "square").map { it.headsign })
    }

    @Test fun coLocatedRailTracksGetAStationPinAndPhysicalBusBaysStaySeparate() {
        val opposite = LatLng(point.lat, point.lng + 0.00025)
        val a = Transitous.Stop("track1", "railway", "Opava východ", point, setOf(Vehicle.TRAIN))
        val b = a.copy(id = "track2")
        val bus = Transitous.Stop("bay1", "buses", "Východní nádraží", point, setOf(Vehicle.BUS))
        val other = bus.copy(id = "bay2", at = opposite)
        val markers = Transitous.mapStopPlaces(listOf(a, b, bus, other))

        assertEquals(setOf("transit-station:railway", "transit:bay1", "transit:bay2"), markers.map { it.id }.toSet())
        assertEquals(Vehicle.TRAIN, TransitMapStop.vehicle(markers.single(TransitMapStop::isStation)))
        assertEquals(setOf("transit:track1", "transit:track2"),
            Transitous.mapStopPlaces(listOf(a, b.copy(at = opposite))).map { it.id }.toSet())
    }
}
