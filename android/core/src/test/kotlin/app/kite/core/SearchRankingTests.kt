package app.kite.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRankingTests {
    @Test
    fun `any primary landmark or mall outranks closer ATMs lockers and parking`() {
        val center = LatLng(50.088, 14.428)
        val atm = Place("a1", "Bankomat Palladium", LatLng(50.0885, 14.429), "google", category = "ATM", reviewCount = 2)
        val locker = Place("a2", "Z-BOX Palladium", LatLng(50.0884, 14.429), "google", category = "Parcel locker", reviewCount = 1)
        val parking = Place("a3", "Parkoviště Palladium", LatLng(50.0888, 14.429), "google", category = "Parking", rating = 4.0, reviewCount = 90)
        val mall = Place("a4", "Palladium", LatLng(50.0894, 14.4295), "google", category = "Shopping mall", rating = 4.5, reviewCount = 24000)

        val ranked = PlaceSearch.forMap("palladium", center, 10_000.0, listOf(atm, locker, parking, mall))
        assertEquals("Palladium", ranked.first().name)
    }

    @Test
    fun `santovka ranks Galerie Santovka first ahead of closer sub-venues and never jumps to Slovak village Santovka`() {
        val olomoucCenter = LatLng(49.5938, 17.2509)
        val parking = Place("p1", "Parkoviště P1 Galerie Šantovka", LatLng(49.5905, 17.2550), "google", category = "Parking", rating = 4.1, reviewCount = 45)
        val locker = Place("p2", "Z-BOX Šantovka", LatLng(49.5902, 17.2548), "google", category = "Locker")
        val kfc = Place("p3", "KFC Galerie Šantovka", LatLng(49.5900, 17.2555), "google", category = "Restaurant", rating = 3.9, reviewCount = 210)
        val mall = Place("p4", "Galerie Šantovka", LatLng(49.5892, 17.2562), "google", category = "Shopping mall", rating = 4.5, reviewCount = 12400)
        val slovakVillage = Place("sk1", "Santovka", LatLng(48.1008, 18.7736), "google", category = "Village", address = "Slovensko")
        val mallSuggest = Place("suggest:abc", "Santovka Shopping Gallery", LatLng(49.5892, 17.2562), "google", address = "Polská 1, Olomouc")

        // Suggest stub must NOT be treated as a geographic boundary candidate.
        assertEquals(false, CityBoundaryLookup.isGeographicCandidate(mallSuggest))

        val ranked = PlaceSearch.forMap("šantovka", olomoucCenter, 12_000.0, listOf(parking, slovakVillage, locker, kfc, mall), listOf(mallSuggest))
        assertEquals("Galerie Šantovka", ranked.first().name)

        // Nominatim polygon for the Slovak village 170 km away must NEVER match the local mall in Olomouc.
        val slovakVillageJson = """
            [{
              "lat": "48.1008",
              "lon": "18.7736",
              "name": "Santovka",
              "display_name": "Santovka, Slovensko",
              "class": "boundary",
              "type": "administrative",
              "boundingbox": ["48.08", "48.12", "18.75", "18.80"],
              "geojson": {
                "type": "Polygon",
                "coordinates": [[[18.75, 48.08], [18.80, 48.08], [18.80, 48.12], [18.75, 48.12], [18.75, 48.08]]]
              }
            }]
        """.trimIndent().toByteArray()
        assertEquals(null, CityBoundaryLookup.parse(slovakVillageJson, "Santovka", LatLng(49.5892, 17.2562), "g1"))
    }

    @Test
    fun `distant city or country with null category beats local restaurant with matching name`() {
        val olomouc = LatLng(49.5938, 17.2509)
        val localCafe = Place("s1", "Paříž", LatLng(49.594, 17.252), "google", category = "Restaurant", rating = 4.2, reviewCount = 55)
        val paris = Place("c1", "Paříž", LatLng(48.8566, 2.3522), "google", address = "Francie", featureId = "0x47e66e1f06e2b70f:0x40b82c3688c9460")
        assertTrue(CityBoundaryLookup.isGeographicCandidate(paris))

        val ranked = PlaceSearch.forMap("Paříž", olomouc, 15_000.0, listOf(paris), listOf(localCafe))
        assertEquals("Paříž", ranked.first().name)
        assertEquals(paris.id, ranked.first().id)

        val germany = Place("de1", "Německo", LatLng(51.1657, 10.4515), "google", category = null, address = "Evropa", featureId = "0x479a721ec2b1be6b:0x75e85d6b8e91e55b")
        assertTrue(CityBoundaryLookup.isGeographicCandidate(germany))
        assertEquals(listOf(germany), PlaceSearch.forMap("Německo", olomouc, 15_000.0, listOf(germany)))
    }

    @Test
    fun `parses both small town boundary and huge country multipolygon using boundingbox`() {
        val pragueCoord = LatLng(50.0755, 14.4378)
        val countryCenterOffset = LatLng(50.90, 10.30)
        val largeCountryJson = """
            [{
              "lat": "51.1657",
              "lon": "10.4515",
              "name": "Deutschland",
              "display_name": "Deutschland",
              "class": "boundary",
              "type": "administrative",
              "importance": 0.92,
              "boundingbox": ["47.27", "55.06", "5.86", "15.04"],
              "geojson": {
                "type": "MultiPolygon",
                "coordinates": [
                  [[[5.9, 47.3], [15.0, 47.3], [15.0, 55.0], [5.9, 55.0], [5.9, 47.3]]],
                  [[[8.3, 54.8], [8.5, 54.8], [8.5, 55.0], [8.3, 55.0], [8.3, 54.8]]]
                ]
              }
            }]
        """.trimIndent().toByteArray()

        // Even though centroid (51.1657, 10.4515) is >70 km from point near border (49.9, 13.8), bbox containment matches!
        val nearBorder = LatLng(49.90, 13.80)
        val parsed = CityBoundaryLookup.parse(largeCountryJson, "Německo", nearBorder, "de1")
        assertNotNull(parsed)
        assertEquals(2, parsed!!.rings.size)

        val nearby = LatLng(49.9387, 17.9026)
        val opavaJson = """
            [{
              "lat": "49.9387",
              "lon": "17.9026",
              "name": "Opava",
              "class": "boundary",
              "type": "administrative",
              "geojson": {
                "type": "Polygon",
                "coordinates": [[[17.85, 49.90], [17.95, 49.90], [17.95, 49.97], [17.85, 49.97], [17.85, 49.90]]]
              }
            }]
        """.trimIndent().toByteArray()
        assertNotNull(CityBoundaryLookup.parse(opavaJson, "Opava", nearby, "ct1"))
        assertTrue(pragueCoord.lat > 0 && countryCenterOffset.lat > 0)
    }

    @Test fun priceParserExtractsLevelsAndAverageSpendPerPerson() {
        val cz = PlacePriceParser.parse("$$", "200–400 Kč", null)
        assertEquals("200–400 Kč", cz.first)
        assertEquals(2, cz.second)
        assertEquals(300, cz.third)

        val czHigh = PlacePriceParser.parse(null, listOf("1 000–1 500 Kč"), null)
        assertEquals("1 000–1 500 Kč", czHigh.first)
        assertEquals(4, czHigh.second)
        assertEquals(1250, czHigh.third)

        val usd = PlacePriceParser.parse("$", "$10–20", 1)
        assertEquals("$10–20", usd.first)
        assertEquals(1, usd.second)
        assertEquals(15, usd.third)

        val symbolsOnly = PlacePriceParser.parse("$$$", null, null)
        assertEquals("$$$", symbolsOnly.first)
        assertEquals(3, symbolsOnly.second)
        assertNull(symbolsOnly.third)

        val places = listOf(
            Place("a", "No Price", LatLng(49.9, 17.9), "google"),
            Place("b", "Expensive", LatLng(49.9, 17.9), "google", priceText = "1 000–1 500 Kč", priceLevel = 4, avgPricePerPerson = 1250),
            Place("c", "Cheap", LatLng(49.9, 17.9), "google", priceText = "150–250 Kč", priceLevel = 1, avgPricePerPerson = 200),
            Place("d", "Tier Only", LatLng(49.9, 17.9), "google", priceText = "$$", priceLevel = 2),
        )
        val sortedAsc = places.sortedWith(
            compareBy<Place> { it.priceSortValue == null }
                .thenBy { it.priceSortValue ?: Double.MAX_VALUE },
        )
        assertEquals(listOf("Cheap", "Tier Only", "Expensive", "No Price"), sortedAsc.map { it.name })

        val sortedDesc = places.sortedWith(
            compareBy<Place> { it.priceSortValue == null }
                .thenByDescending { it.priceSortValue ?: Double.MIN_VALUE },
        )
        assertEquals(listOf("Expensive", "Tier Only", "Cheap", "No Price"), sortedDesc.map { it.name })
    }

    @Test fun priceParserParsesPreviewReviewCodesAndMedianSpend() {
        val czCode = PlacePriceParser.parsePriceCode("E:CZK_400_TO_500", "400–500\u00A0Kč")
        assertNotNull(czCode)
        assertEquals("400–500\u00A0Kč", czCode!!.first)
        assertEquals(450, czCode.second)
        assertEquals(2, czCode.third)

        val czUp = PlacePriceParser.parsePriceCode("E:CZK_1000_UP", "1\u00A0000\u00A0Kč+")
        assertNotNull(czUp)
        assertEquals("1\u00A0000\u00A0Kč+", czUp!!.first)
        assertEquals(4, czUp.third)

        val eurCode = PlacePriceParser.parsePriceCode("E:EUR_20_TO_30", null)
        assertNotNull(eurCode)
        assertEquals("20–30\u00A0€", eurCode!!.first)
        assertEquals(2, eurCode.third)

        // Nested Google /maps/preview/place root[6][175] review attribute answer fallback when p[4] omits pricing
        val previewJson = """
            [null,null,null,null,null,null,
              [null,null,null,null,
                [null,null,null,null,null,null,null,4.7,5790]
              ]
            ]
        """.trimIndent()
        val parsedDirectNull = GoogleJSON.parse(")]}'\n$previewJson")
        assertNull(PlacePriceParser.extractFromPreview(parsedDirectNull).second)

        val padded = MutableList<Any?>(176) { null }
        padded[4] = listOf(null, null, null, null, null, null, null, 4.7, 5790)
        padded[175] = listOf(
            listOf(
                listOf(
                    listOf(listOf(null, null, listOf(null, null, null, null, null, null, listOf(listOf(null, "Cena", listOf(listOf(listOf("E:CZK_400_TO_500"), "400–500 Kč"))))))),
                    listOf(listOf(null, null, listOf(null, null, null, null, null, null, listOf(listOf(null, "Cena", listOf(listOf(listOf("E:CZK_400_TO_500"), "400–500 Kč"))))))),
                    listOf(listOf(null, null, listOf(null, null, null, null, null, null, listOf(listOf(null, "Cena", listOf(listOf(listOf("E:CZK_600_TO_800"), "600–800 Kč"))))))),
                ),
            ),
        )
        val previewRoot = listOf(null, null, null, null, null, null, padded)
        val extracted = PlacePriceParser.extractFromPreview(previewRoot)
        assertEquals("400–500 Kč", extracted.first)
        assertEquals(2, extracted.second)
        assertEquals(450, extracted.third)
    }

    @Test fun cityBoundaryRejectsFuelStationsAndSubstringFalsePositives() {
        val pos = LatLng(50.08, 14.43)
        val nonGeo = listOf(
            Place("fuel1", "Orlen", pos, "google", category = "Gas station"),
            Place("fuel2", "Shell", pos, "google", category = "Fuel station", fuelStation = true),
            Place("ev1", "PREpoint", pos, "google", category = "Electric vehicle charging station"),
            Place("rail1", "Praha hl.n.", pos, "google", category = "Train station"),
            Place("re1", "RE/MAX", pos, "google", category = "Real estate agency"),
            Place("pg1", "Dětské hřiště", pos, "osm", category = "Playground"),
        )
        for (p in nonGeo) {
            assertEquals("Expected ${p.name} (${p.category}) not to be treated as geographic boundary", false, CityBoundaryLookup.isGeographicCandidate(p))
        }
        val geo = listOf(
            Place("city1", "Vídeň", LatLng(48.2082, 16.3738), "google", category = "City"),
            Place("city2", "Praha", pos, "google", category = "Hlavní město"),
            Place("country1", "Rakousko", LatLng(47.5162, 14.5501), "google", category = "Stát"),
        )
        for (p in geo) {
            assertTrue("Expected ${p.name} (${p.category}) to be geographic candidate", CityBoundaryLookup.isGeographicCandidate(p))
        }
    }

    @Test fun fuelWebQuoteCacheStoresAndRetrievesQuotes() {
        val q = FuelPrices.Quote(listOf("N95 36,90 Kč", "Nafta 35,50 Kč"), System.currentTimeMillis() / 1000)
        FuelPrices.putWebQuote("test-station-1", q)
        val hit = FuelPrices.cachedWebQuote("test-station-1")
        assertNotNull(hit)
        assertEquals(q.labels, hit!!.labels)
        assertNull(FuelPrices.cachedWebQuote("nonexistent-station-xyz"))
    }
}
