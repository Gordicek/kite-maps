package app.kite.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRankingTests {
    @Test
    fun `santovka ranks Galerie Santovka first ahead of closer sub-venues`() {
        val olomoucCenter = LatLng(49.5938, 17.2509)
        val parking = Place(
            id = "p1",
            name = "Parkoviště P1 Galerie Šantovka",
            location = LatLng(49.5905, 17.2550),
            source = "google",
            category = "Parking",
            rating = 4.1,
            reviewCount = 45,
        )
        val locker = Place(
            id = "p2",
            name = "Z-BOX Šantovka",
            location = LatLng(49.5902, 17.2548),
            source = "google",
            category = "Locker",
        )
        val kfc = Place(
            id = "p3",
            name = "KFC Galerie Šantovka",
            location = LatLng(49.5900, 17.2555),
            source = "google",
            category = "Restaurant",
            rating = 3.9,
            reviewCount = 210,
        )
        val mall = Place(
            id = "p4",
            name = "Galerie Šantovka",
            location = LatLng(49.5892, 17.2562),
            source = "google",
            category = "Shopping mall",
            rating = 4.5,
            reviewCount = 12400,
        )

        val ranked = PlaceSearch.forMap("santovka", olomoucCenter, 12_000.0, listOf(parking, locker, kfc, mall))
        assertEquals("Galerie Šantovka", ranked.first().name)
    }

    @Test
    fun `opava ranks city exact match first and parses city boundary geojson`() {
        val nearby = LatLng(49.9387, 17.9026)
        val station = Place(
            id = "st1",
            name = "Opava východ",
            location = LatLng(49.936, 17.909),
            source = "google",
            category = "Train station",
            reviewCount = 300,
        )
        val city = Place(
            id = "ct1",
            name = "Opava",
            location = nearby,
            source = "google",
            category = "Locality",
        )
        val ranked = PlaceSearch.forMap("opava", nearby, 25_000.0, listOf(station, city))
        assertEquals("Opava", ranked.first().name)
        assertTrue(CityBoundaryLookup.isGeographicPlace(city))

        val sampleJson = """
            [{
              "lat": "49.9387",
              "lon": "17.9026",
              "class": "boundary",
              "type": "administrative",
              "geojson": {
                "type": "Polygon",
                "coordinates": [[[17.85, 49.90], [17.95, 49.90], [17.95, 49.97], [17.85, 49.97], [17.85, 49.90]]]
              }
            }]
        """.trimIndent().toByteArray()
        val parsed = CityBoundaryLookup.parse(sampleJson, "Opava", nearby, "ct1")
        assertNotNull(parsed)
        assertEquals(1, parsed!!.rings.size)
        assertEquals(5, parsed.rings.first().size)
    }
}
