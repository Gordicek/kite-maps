package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SignpostAndTransitTests {
    @Test fun parsesOsrmHighwaySignsAndMapboxBannerInstructions() {
        val signs = OSRM.Signs("D35, E462: Brno, Prostějov", "272", "Olomoucká")
        assertEquals(listOf("D35", "E462"), signs.refs)
        assertEquals("Brno, Prostějov", signs.towardNames)
        assertEquals("272", signs.number)

        val bannerJson = Json.parse(
            """
            [{
              "primary": {
                "text": "Exit 37A Brno / Ostrava",
                "components": [
                  {"type": "exit-number", "text": "37A"},
                  {"type": "icon", "text": "D1", "mapbox_shield": {"display_ref": "D1"}},
                  {"type": "text", "text": "Brno"},
                  {"type": "delimiter", "text": "/"},
                  {"type": "text", "text": "Ostrava"}
                ]
              }
            }]
            """.trimIndent(),
        )
        val banner = OSRM.parseBannerSign(bannerJson)
        assertNotNull(banner)
        assertEquals("37A", banner.exitCode)
        assertEquals(listOf("D1"), banner.refs)
        assertEquals("Brno Ostrava", banner.destination)
    }

    @Test fun distinguishesTramBusAndMixedStopsAccurately() {
        assertEquals(TransitLeg.Vehicle.TRAM, TransitLeg.Vehicle.of("LIGHT_RAIL"))
        assertEquals(TransitLeg.Vehicle.TRAM, TransitLeg.Vehicle.of("TRAM"))
        assertEquals(TransitLeg.Vehicle.TROLLEYBUS, TransitLeg.Vehicle.of("TROLLEYBUS"))
        assertEquals(TransitLeg.Vehicle.BUS, TransitLeg.Vehicle.of("BUS"))

        val tramStop = Place("osm:1", "Tržnice", LatLng(49.59, 17.25), "osm", category = "Tram stop")
        assertEquals(TransitLeg.Vehicle.TRAM, TransitMapStop.vehicle(tramStop))

        val mixedStop = Place("osm:2", "Hlavní nádraží", LatLng(49.59, 17.28), "osm", category = "Bus and tram stop")
        assertNull(TransitMapStop.vehicle(mixedStop))
    }
}
