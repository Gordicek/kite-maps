package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FuelPricesTests {
    @Test fun onlyUsesPriceLikeGoogleLabels() {
        assertEquals("$3.95/Regular", FuelPrices.googleLabel("$3.95/Regular"))
        assertEquals("36,90 Kč/l", FuelPrices.googleLabel("36,90\u00a0Kč/l"))
        assertNull(FuelPrices.googleLabel("Diesel B7"))
        assertNull(FuelPrices.googleLabel("Open until 10 pm"))
    }

    @Test fun onlyMatchesRecentAndUnambiguousPrices() {
        val stations = FuelPrices.readStations(
            """
            brand,lat,lng,e10,e5,b7s,b7p,updated
            "A, Fuels",51.50000,-0.12000,153.9,,160,,1785000000
            B,51.50000,-0.12060,157,,162,,1785000000
            C,52.60,-1.3,999,,,,1785000000
            """.trimIndent().reader(),
        )
        assertEquals(2, stations.size)
        val now = 1785000000 + 100L
        assertEquals(listOf("E10 153.9 p/L", "Diesel 160 p/L"), FuelPrices.match(LatLng(51.5, -0.12), stations, now)?.labels)
        assertNull(FuelPrices.match(LatLng(51.5, -0.1203), stations, now))
        assertNull(FuelPrices.match(LatLng(51.5, -0.12), stations, now + 8 * 86400))
    }

    @Test fun stationsKeepOneListingPerForecourtAndStartWithTheNearest() {
        val here = LatLng(49.6, 17.25)
        fun station(id: String, name: String, distance: Double, source: String, price: String? = null, open: Boolean? = null) =
            Place(id, name, LatLng(here.lat, here.lng + distance), source, category = "Fuel",
                fuelStation = true, fuelPrice = price, openNow = open)
        val duplicate = station("osm-1", "Shell", 0.00052, "osm")
        val primary = station("google-1", "Shell", 0.0005, "google", price = "36,90 Kč/l", open = true)
        val otherEntrance = station("osm-2", "Shell Express", 0.00065, "osm")
        val nearby = station("osm-3", "Orlen", 0.0001, "osm")
        val farther = station("google-2", "Shell", 0.0040, "google", open = true)
        assertEquals(listOf("osm-3", "google-1", "google-2"),
            FuelPrices.rankedStations(listOf(farther, duplicate, nearby, otherEntrance, primary), here).map { it.id })
    }

    @Test fun parsesKdeTankovatAndMatchesByPlaceIdAndBrand() {
        val now = java.time.OffsetDateTime.parse("2026-12-01T17:00:00+00:00").toEpochSecond()
        val n95 = """
            {"stations":[
              {"id":2075,"name":"Globus čerpací stanice","title":"Globus Pražská","brand":"Globus","lat":49.6012,"lng":17.2192,"google_place_id":"ChIJ_globus","price":{"price_czk":35.9,"updated_at":"2026-12-01T11:17:44+00:00","stale":false}},
              {"id":2073,"name":"ORLEN","title":"Orlen Olomouc","brand":"ORLEN","lat":49.5930,"lng":17.2500,"google_place_id":"ChIJ_orlen","price":{"price_czk":37.9,"updated_at":"2026-11-30T14:00:00+00:00","stale":false}},
              {"id":9999,"name":"Stale Pump","title":"Stale","brand":"Shell","lat":49.5930,"lng":17.2505,"google_place_id":"ChIJ_stale","price":{"price_czk":39.9,"updated_at":"2026-11-10T10:00:00+00:00","stale":true}}
            ]}
        """.trimIndent()
        val nafta = """
            {"stations":[
              {"id":2075,"name":"Globus čerpací stanice","title":"Globus Pražská","brand":"Globus","lat":49.6012,"lng":17.2192,"google_place_id":"ChIJ_globus","price":{"price_czk":40.5,"updated_at":"2026-12-01T11:17:44+00:00","stale":false}},
              {"id":2073,"name":"ORLEN","title":"Orlen Olomouc","brand":"ORLEN","lat":49.5930,"lng":17.2500,"google_place_id":"ChIJ_orlen","price":{"price_czk":42.5,"updated_at":"2026-12-01T08:00:00+00:00","stale":false}}
            ]}
        """.trimIndent()
        val stations = FuelPrices.parseKdeTankovatNear(n95, nafta, now)
        assertEquals(2, stations.size)

        // Exact google_place_id match even if coordinates drift slightly
        val globus = Place("g:1", "Globus", LatLng(49.605, 17.225), "google", fuelStation = true, placeId = "ChIJ_globus")
        assertEquals(listOf("N95 35,90 Kč", "Nafta 40,50 Kč"), FuelPrices.matchCzechStation(globus, stations)?.labels)

        // Brand + proximity match without placeId
        val orlen = Place("osm:2", "Benzina ORLEN", LatLng(49.5932, 17.2502), "osm", fuelStation = true)
        assertEquals(listOf("N95 37,90 Kč", "Nafta 42,50 Kč"), FuelPrices.matchCzechStation(orlen, stations)?.labels)

        // Never cross-match a different brand across the street
        val shell = Place("osm:3", "Shell", LatLng(49.5931, 17.2501), "osm", fuelStation = true)
        assertNull(FuelPrices.matchCzechStation(shell, stations))
    }

}
