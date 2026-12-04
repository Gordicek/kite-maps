package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FuelStopAccessTests {
    private val station = Place("station", "ORLEN", LatLng(48.9, 16.7), "osm", category = "Gas station")

    @Test fun motorwayAdjacentStationRequiresPublicServiceRoadGeometry() {
        val data = """
            {"elements":[
                {"type":"way","tags":{"highway":"motorway"}},
                {"type":"node","tags":{"amenity":"fuel"},"lat":48.9,"lon":16.7},
                {"type":"way","tags":{"highway":"service","motor_vehicle":"private"},
                 "geometry":[{"lat":48.8999,"lon":16.7},{"lat":48.9005,"lon":16.7}]},
                {"type":"way","tags":{"highway":"service","access":"customers"},
                 "geometry":[{"lat":48.8997,"lon":16.7002},{"lat":48.9006,"lon":16.7002}]}
            ]}
        """.trimIndent().encodeToByteArray()
        val approach = FuelStopAccess.approaches(station, data).single()
        assertTrue(approach.isReachedBy(listOf(LatLng(48.8997, 16.7002), LatLng(48.9006, 16.7002))))
        assertTrue(approach.isReachedBy(listOf(LatLng(48.8997, 16.7002), approach.waypoint), destination = true))
        assertFalse(approach.isReachedBy(listOf(LatLng(48.8997, 16.7), LatLng(48.9006, 16.7))))
        assertFalse(approach.isReachedBy(listOf(LatLng(48.9, 16.699), LatLng(48.9, 16.701))))
    }

    @Test fun motorwayAdjacentStationDoesNotFallBackToItsPin() {
        val data = """{"elements":[{"type":"way","tags":{"highway":"motorway"}}]}""".encodeToByteArray()
        assertTrue(FuelStopAccess.approaches(station, data).isEmpty())
    }

    @Test fun ordinaryStreetStationMayUseItsPin() {
        assertEquals(station.location, FuelStopAccess.approaches(station, """{"elements":[]}""".encodeToByteArray()).single().waypoint)
    }

    @Test fun confirmationRequiresAMaterialIncrease() {
        assertFalse(FuelStopAccess.needsConfirmation(175.0, 60.0))
        assertTrue(FuelStopAccess.needsConfirmation(400.0, 180.0))
    }

    @Test fun chargingAndParkingDoNotCountAsFuel() {
        assertTrue(FuelStopAccess.isFuelRequest("Najdi mi nejbližší benzínku Shell"))
        assertFalse(FuelPrices.isStation(station.copy(category = "Parking")))
        assertFalse(FuelPrices.isStation(station.copy(category = "Electric vehicle charging station")))
        assertTrue(FuelPrices.isStation(station))
    }
}
