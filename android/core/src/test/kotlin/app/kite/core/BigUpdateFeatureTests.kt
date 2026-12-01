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
    fun googleTransitUrlAndCursorsSupportOptionsTimezoneAndPaging() {
        val url = GoogleTransitParser.buildTransitUrl(
            origin = LatLng(35.8997, 14.5146),
            destination = LatLng(35.8575, 14.4775),
            timeMillis = 1_764_500_000_000L,
            arriveBy = false,
            options = TransitOptions(direct = true, modes = setOf(TransitModeFilter.BUS)),
            tzOffsetSeconds = 10_800,
        )
        assertTrue(url.contains("!3e3"))
        assertTrue(url.contains("!4e2"))
        assertTrue(url.contains("!5e0"))
        assertTrue(url.contains("!6e0"))
        assertTrue(url.contains("35.8997"))
        assertTrue(url.contains("google.com/maps/dir/"))

        val t1 = TransitTrip(depart = 1_764_500_000_000L, arrive = 1_764_501_800_000L, durationSeconds = 1800.0, transfers = 0, legs = emptyList(), id = "a")
        val t2 = TransitTrip(depart = 1_764_503_600_000L, arrive = 1_764_505_400_000L, durationSeconds = 1800.0, transfers = 0, legs = emptyList(), id = "b")
        val earlierRaw = GoogleTransitParser.buildEarlierCursor(listOf(t1, t2), fallbackAnchorMs = 1_764_500_000_000L, tzOffsetSeconds = 3600)
        val laterRaw = GoogleTransitParser.buildLaterCursor(listOf(t1, t2), fallbackAnchorMs = 1_764_500_000_000L, tzOffsetSeconds = 3600)
        assertNotNull(earlierRaw)
        assertNotNull(laterRaw)

        val earlier = GoogleTransitParser.parseCursor(earlierRaw)
        val later = GoogleTransitParser.parseCursor(laterRaw)
        assertNotNull(earlier)
        assertNotNull(later)
        assertTrue(earlier!!.earlier)
        assertTrue(earlier.arriveBy)
        assertEquals(1_764_501_800_000L - 60_000L, earlier.timeMillis)
        assertEquals(3600L, earlier.tzOffsetSeconds)
        assertTrue(!later!!.earlier)
        assertTrue(!later.arriveBy)
        assertEquals(1_764_503_600_000L + 60_000L, later.timeMillis)
    }

    @Test
    fun czechFuelParsersAndEvFilterWorkCorrectly() {
        val onoHtml = """<div class="divrow2"><div class="divprgw">NATURAL 95</div><div class="divprice"> 35<sup>90</sup> </div></div><div class="divrow2"><div class="divprbw">DIESEL</div><div class="divprice"> 40<sup>50</sup> </div></div>"""
        val ono = FuelPrices.parseTankOnoHtml(onoHtml, 1_700_000_000L)
        assertNotNull(ono)
        assertEquals(listOf("N95 35,90 Kč", "Nafta 40,50 Kč"), ono!!.labels)

        val nowSec = java.time.LocalDate.of(2026, 12, 1)
            .atStartOfDay(java.time.ZoneId.of("Europe/Prague")).toEpochSecond()
        val n95Html = """<script>var data = [{"id":101,"x":50.0800,"y":14.4200,"cena":39.4,"nazev":"Benzina ORLEN","z_dne":"30.11.2026"},{"id":102,"x":50.0804,"y":14.4200,"cena":40.9,"nazev":"Shell Praha","z_dne":"29.11.2026"},{"id":103,"x":50.0900,"y":14.4300,"cena":35.5,"nazev":"Old Stale","z_dne":"01.01.2025"}];</script>"""
        val dieselHtml = """<script>var data = [{"id":101,"x":50.0800,"y":14.4200,"cena":41.9,"nazev":"Benzina ORLEN","z_dne":"30.11.2026"}];</script>"""
        val stations = FuelPrices.parseCeskyBenzinStations(n95Html, dieselHtml, nowSec)
        assertEquals(2, stations.size)

        val orlenPlace = Place(id = "p1", name = "ORLEN Benzina", location = LatLng(50.0801, 14.4201), source = "google", category = "Čerpací stanice")
        val orlenQuote = FuelPrices.matchCzechStation(orlenPlace, stations)
        assertNotNull(orlenQuote)
        assertEquals(listOf("N95 39,40 Kč", "Nafta 41,90 Kč"), orlenQuote!!.labels)

        val shellPlace = Place(id = "p2", name = "Shell", location = LatLng(50.0804, 14.4201), source = "google", category = "Čerpací stanice")
        val shellQuote = FuelPrices.matchCzechStation(shellPlace, stations)
        assertNotNull(shellQuote)
        assertEquals(listOf("N95 40,90 Kč"), shellQuote!!.labels)

        // Different major brand across the street (OMV next to Shell/ORLEN) must NOT borrow their price.
        val omvPlace = Place(id = "p3", name = "OMV", location = LatLng(50.0802, 14.4200), source = "google", category = "Čerpací stanice")
        assertNull(FuelPrices.matchCzechStation(omvPlace, stations))

        // Far away station with no data returns null (no fake national average).
        val farPlace = Place(id = "p4", name = "EuroOil", location = LatLng(49.2000, 16.6000), source = "google", category = "Čerpací stanice")
        assertNull(FuelPrices.matchCzechStation(farPlace, stations))

        val ev = Place(id = "ev1", name = "Tesla Supercharger", location = LatLng(50.0, 14.4), source = "google", category = "EV charging station")
        val petrol = Place(id = "f1", name = "Tank ONO", location = LatLng(50.0, 14.4), source = "google", category = "Čerpací stanice")
        assertTrue(FuelPrices.isEvCharger(ev))
        assertTrue(!FuelPrices.isStation(ev))
        assertTrue(FuelPrices.isStation(petrol))
        assertEquals("fuel", OutdoorData.kind("benzinka"))
        assertEquals("fuel", OutdoorData.kind("petrol station"))
    }

    @Test
    fun vehicleProfilesAndCountryVignettesResolveTollsAccurately() {
        val prague = LatLng(50.0755, 14.4378)
        val brno = LatLng(49.1951, 16.6068)
        val vienna = LatLng(48.2082, 16.3738)

        // Car with CZ vignette inside Czechia -> tolls allowed, no missing vignettes.
        val czCar = VehicleProfiles.resolve(
            profile = VehicleProfile.CAR_VIGNETTE,
            ownedVignettes = setOf("CZ"),
            autoCountryVignette = true,
            points = listOf(prague, brno),
            manualAvoidHighways = false,
            manualAvoidTolls = false,
        )
        assertTrue(!czCar.avoidTolls)
        assertTrue(!czCar.avoidHighways)
        assertTrue(czCar.missingVignettes.isEmpty())

        // Cross-border Prague -> Vienna with only CZ vignette -> detects missing AT vignette & avoids tolls.
        val toVienna = VehicleProfiles.resolve(
            profile = VehicleProfile.CAR_VIGNETTE,
            ownedVignettes = setOf("CZ"),
            autoCountryVignette = true,
            points = listOf(prague, vienna),
            manualAvoidHighways = false,
            manualAvoidTolls = false,
        )
        assertTrue(toVienna.avoidTolls)
        assertTrue(VignetteCountry.AT in toVienna.missingVignettes)

        // Motorcycle in CZ without CZ vignette -> motorcycles are exempt in CZ!
        val czMoto = VehicleProfiles.resolve(
            profile = VehicleProfile.MOTORCYCLE,
            ownedVignettes = emptySet(),
            autoCountryVignette = true,
            points = listOf(prague, brno),
            manualAvoidHighways = false,
            manualAvoidTolls = false,
        )
        assertTrue(!czMoto.avoidTolls)
        assertTrue(czMoto.missingVignettes.isEmpty())

        // No highways profile forces both flags.
        val noHwy = VehicleProfiles.resolve(
            profile = VehicleProfile.CAR_NO_HIGHWAYS,
            ownedVignettes = setOf("CZ", "AT"),
            autoCountryVignette = true,
            points = listOf(prague, brno),
            manualAvoidHighways = false,
            manualAvoidTolls = false,
        )
        assertTrue(noHwy.avoidHighways)
        assertTrue(noHwy.avoidTolls)
    }

    @Test
    fun offlineSearchAndOfflineRouterHandleSavedPlacesCachedReverseAndRejoin() {
        val prague = LatLng(50.0755, 14.4378)
        val candidates = listOf(
            Place(id = "1", name = "Karlův most", location = LatLng(50.0865, 14.4114), source = "offline", address = "Praha 1"),
            Place(id = "2", name = "Václavské náměstí", location = LatLng(50.0813, 14.4270), source = "offline", address = "Nové Město"),
            Place(id = "3", name = "Benzina ORLEN", location = LatLng(50.0700, 14.4300), source = "offline", category = "Čerpací stanice"),
        )
        val hits = OfflineSearch.search("karluv", prague, candidates)
        assertEquals(1, hits.size)
        assertEquals("1", hits[0].id)

        // Cached forward route can be reused in reverse offline (return trip!).
        val cached = OfflineRouter.CachedRoute(
            mode = TravelMode.DRIVE,
            summary = "D1",
            distanceMeters = 5_000.0,
            typicalSeconds = 400.0,
            polyline = listOf(LatLng(50.070, 14.420), LatLng(50.080, 14.430), LatLng(50.090, 14.440)),
            savedAt = 1_764_500_000_000L,
        )
        val returnTrip = OfflineRouter.findCachedRoute(
            from = LatLng(50.0902, 14.4401),
            to = LatLng(50.0701, 14.4202),
            mode = TravelMode.DRIVE,
            cached = listOf(cached),
        )
        assertNotNull(returnTrip)
        assertEquals("offline", returnTrip!!.source)
        assertTrue(returnTrip.polyline.first().lat > returnTrip.polyline.last().lat)

        // Off-route rejoin preserves destination and remaining route cleanly.
        val rejoined = OfflineRouter.rejoinRoute(LatLng(50.075, 14.435), returnTrip)
        assertNotNull(rejoined)
        assertEquals("offline", rejoined!!.source)
        assertTrue(rejoined.maneuvers.any { it.type == ManeuverType.ARRIVE })

        // On-device A* routes over connected local OSM segments.
        val way1 = listOf(LatLng(50.000, 14.000), LatLng(50.005, 14.000))
        val way2 = listOf(LatLng(50.005, 14.000), LatLng(50.005, 14.008))
        val graphRoute = OfflineRouter.buildFallbackRoute(
            from = LatLng(50.000, 14.000),
            to = LatLng(50.005, 14.008),
            mode = TravelMode.DRIVE,
            cachedWays = listOf(way1, way2),
        )
        assertTrue(graphRoute.summary.orEmpty().contains("Cached roads"))
        assertTrue(graphRoute.polyline.size >= 3)
    }

    @Test
    fun countryTollCatalogSupportsCzechDiacriticFreeSearchAndBrandFuelDetection() {
        val greece = CountryTollCatalog.search("recko")
        assertEquals("GR", greece.firstOrNull()?.code)
        val bulgaria = CountryTollCatalog.search("bulhar", excludeCodes = setOf("CZ"))
        assertEquals("BG", bulgaria.firstOrNull()?.code)
        val excluded = CountryTollCatalog.search("bulhar", excludeCodes = setOf("BG"))
        assertTrue(excluded.none { it.code == "BG" })
        assertNotNull(CountryTollCatalog.byCode("GR"))

        // Czech fuel brand detected even when Google category is generic/missing.
        val molNoCat = Place(id = "m1", name = "MOL Fresh Corner", location = LatLng(50.08, 14.42), source = "google", category = "Convenience store")
        assertTrue(FuelPrices.isStation(molNoCat))

        // Globus Olomouc official live page parser & Google Maps live station text parser.
        val globusHtml = """["Natural 95","35,90","Natural 95 Plus","36,90","Diesel","40,50","Diesel Plus","41,50"]"""
        val gQuote = FuelPrices.parseGlobusHtml(globusHtml, 1_764_500_000L)
        assertNotNull(gQuote)
        assertEquals(listOf("N95 35,90 Kč", "Nafta 40,50 Kč"), gQuote!!.labels)

        val gMapsText = "ORLEN Olomouc · Natural 95 38,90 Kč · Nafta 42,50 Kč · Aktualizováno dnes"
        val gmQuote = FuelPrices.parseGoogleFuelSnapshot(gMapsText, 1_764_500_000L)
        assertNotNull(gmQuote)
        assertEquals(listOf("N95 38,90 Kč", "Nafta 42,50 Kč"), gmQuote!!.labels)
    }
}
