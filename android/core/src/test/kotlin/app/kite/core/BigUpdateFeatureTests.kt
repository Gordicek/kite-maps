package app.kite.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BigUpdateFeatureTests {
    @Test
    fun stopOptimizerFindsShortestOrderBetweenFixedEndpoints() {
        val origin = LatLng(50.000, 14.400)
        val dest = LatLng(50.040, 14.400)
        val s1 = Place(id = "s1", name = "First", location = LatLng(50.010, 14.400), source = "osm")
        val s2 = Place(id = "s2", name = "Second", location = LatLng(50.020, 14.400), source = "osm")
        val s3 = Place(id = "s3", name = "Third", location = LatLng(50.030, 14.400), source = "osm")

        val optimized = StopOptimizer.optimizeOrder(origin, listOf(s3, s1, s2), dest)
        assertEquals(listOf("s1", "s2", "s3"), optimized.map { it.id })
    }

    @Test
    fun gpxExportAndImportRoundTripsWaypointsWithEscaping() {
        val places = listOf(
            Place(id = "p1", name = "Café & Bakery <Old>", location = LatLng(50.087, 14.421), source = "osm", address = "Prague 1"),
            Place(id = "p2", name = "Valletta Gate", location = LatLng(35.896, 14.509), source = "osm"),
        )
        val route = Route(
            mode = TravelMode.DRIVE,
            polyline = listOf(LatLng(50.087, 14.421), LatLng(50.089, 14.425)),
            distanceMeters = 1200.0,
            typicalSeconds = 180.0,
            trafficSeconds = null,
            summary = "Main road",
            maneuvers = mutableListOf(),
            source = "mapbox",
        )

        val gpx = GpxKml.exportGpx("Weekend & Trip", places, route)
        assertTrue(gpx.contains("<trkpt lat=\"50.087\" lon=\"14.421\"/>"))
        assertTrue(gpx.contains("Caf"))

        val imported = GpxKml.importPlaces(gpx)
        assertEquals(2, imported.size)
        assertEquals("Café & Bakery <Old>", imported[0].name)
        assertEquals("Prague 1", imported[0].address)
        assertEquals(50.087, imported[0].location.lat, 1e-4)
        assertEquals("Valletta Gate", imported[1].name)
    }

    @Test
    fun kmlImportReadsPlacemarksWithLngLatOrder() {
        val kml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <Placemark>
                  <name>Blue Lagoon</name>
                  <description>Comino Island</description>
                  <Point><coordinates>14.3245,36.0132,0</coordinates></Point>
                </Placemark>
              </Document>
            </kml>
        """.trimIndent()

        val imported = GpxKml.importPlaces(kml)
        assertEquals(1, imported.size)
        assertEquals("Blue Lagoon", imported[0].name)
        assertEquals("Comino Island", imported[0].address)
        assertEquals(36.0132, imported[0].location.lat, 1e-4)
        assertEquals(14.3245, imported[0].location.lng, 1e-4)
    }

    @Test
    fun transitLeaveCountdownAccountsForWalkAndLearnedPace() {
        val now = 1_700_000_000_000L
        val boardAt = now + 15 * 60_000L // 15 min from now
        val walkLeg = TransitLeg(
            isWalk = true,
            mode = "WALK",
            fromName = "Home",
            toName = "Stop A",
            durationSeconds = 300.0, // 5 min at 1.3 m/s -> 390 m
            distanceMeters = 390.0,
        )
        val rideLeg = TransitLeg(
            isWalk = false,
            mode = "BUS",
            line = "119",
            fromName = "Stop A",
            toName = "Airport",
            depart = boardAt,
            arrive = boardAt + 20 * 60_000L,
            durationSeconds = 1200.0,
            distanceMeters = 5000.0,
        )
        val trip = TransitTrip(
            depart = now + 10 * 60_000L,
            arrive = boardAt + 20 * 60_000L,
            durationSeconds = 1500.0,
            transfers = 0,
            legs = listOf(walkLeg, rideLeg),
            id = "t1",
        )

        val normal = trip.leaveCountdown(now)
        assertNotNull(normal)
        // 15 min - 5 min walk - 1 min cushion = 9 min (540s)
        assertEquals(540L, normal!!.secondsUntilLeave)

        val fastWalker = trip.leaveCountdown(now, walkingPace = 1.95)
        assertNotNull(fastWalker)
        // Faster walker needs less walk time, so can leave later!
        assertTrue(fastWalker!!.secondsUntilLeave > normal.secondsUntilLeave)

        // Trip 5 hours in the future returns null (not imminent)
        assertNull(trip.leaveCountdown(now - 5 * 3600_000L))
    }

    @Test
    fun googleTransitUrlUsesTransitModeAndCoordinates() {
        val url = GoogleTransitParser.buildTransitUrl(
            origin = LatLng(35.8997, 14.5146),
            destination = LatLng(35.8575, 14.4775),
        )
        assertTrue(url.contains("!3e3"))
        assertTrue(url.contains("35.8997"))
        assertTrue(url.contains("14.5146"))
        assertTrue(url.contains("google.com/maps/dir/"))
    }

    @Test
    fun czechFuelParsersAndEvFilterWorkCorrectly() {
        val onoHtml = """<div class="divrow2"><div class="divprgw">NATURAL 95</div><div class="divprice"> 35<sup>90</sup> </div></div><div class="divrow2"><div class="divprbw">DIESEL</div><div class="divprice"> 40<sup>50</sup> </div></div>"""
        val ono = FuelPrices.parseTankOnoHtml(onoHtml, 1_700_000_000L)
        assertNotNull(ono)
        assertEquals(listOf("N95 35,90 Kč", "Nafta 40,50 Kč"), ono!!.labels)

        val avgJson = """[{"kod":"benzin-cz","data":[{"den":"2026-11-29","mena":"CZK","hodnota":37.33}]},{"kod":"motorova-nafta","data":[{"den":"2026-11-29","mena":"CZK","hodnota":41.85}]}]"""
        val avg = FuelPrices.parseCzechAverageJson(avgJson, 1_700_000_000L)
        assertNotNull(avg)
        assertTrue(avg!!.isRegionalAverage)
        assertEquals(listOf("Ø ČR N95 37,33 Kč", "Nafta 41,85 Kč"), avg.labels)

        val ev = Place(id = "ev1", name = "Tesla Supercharger", location = LatLng(50.0, 14.4), source = "google", category = "EV charging station")
        val petrol = Place(id = "f1", name = "Tank ONO", location = LatLng(50.0, 14.4), source = "google", category = "Čerpací stanice")
        assertTrue(FuelPrices.isEvCharger(ev))
        assertTrue(!FuelPrices.isStation(ev))
        assertTrue(FuelPrices.isStation(petrol))
        assertEquals("fuel", OutdoorData.kind("benzinka"))
        assertEquals("fuel", OutdoorData.kind("petrol station"))
    }
}
