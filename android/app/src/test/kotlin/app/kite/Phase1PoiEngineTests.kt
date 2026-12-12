package app.kite

import app.kite.core.LatLng
import app.kite.core.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase1PoiEngineTests {
    private val prague = LatLng(50.0875, 14.4212)

    @Test fun firstPinsAreSparseAndIndependentOfArrivalOrder() {
        val cafe = Place("cafe", "Kavárna", prague, "google")
        val major = cafe.copy(id = "museum")
        val other = cafe.copy(id = "station", location = LatLng(50.117, 14.42))
        assertEquals(listOf(3, 0, 0), AmbientPlaces.revealTiers(listOf(cafe, major, other), doubleArrayOf(6.1, 7.3, 7.0)).toList())
        assertEquals(listOf(0, 3), AmbientPlaces.revealTiers(listOf(major, cafe), doubleArrayOf(7.3, 6.1)).toList())
        for (density in MapPoiDensity.entries) {
            assertTrue(density.reviewedZoom >= 14.5)
            assertTrue(density.dotMinZoom < density.reviewedZoom)
            assertTrue(density.osmMinZoom >= density.reviewedZoom)
            for (reviewed in listOf(null, false, true)) {
                val filter = KiteMap.ambientVisibility(reviewed, density)
                assertTrue(filter.contains("blockTier"))
                assertTrue(app.kite.core.Json.parse(filter) is List<*>)
            }
        }
    }

    @Test fun partialRecordsDoNotFreezeAnEmptyScore() {
        val stability = AmbientStability()
        val p = Place("1", "Kavárna", prague, "google", category = "cafe")
        stability.remember(listOf(p, p.copy(id = "2", reviewCount = 500)))
        val rich = p.copy(reviewCount = 900, rating = 4.7)
        stability.remember(listOf(rich))
        assertEquals(AmbientProminence.score(rich), stability.prominenceOf(p), .001)
    }

    @Test fun ambientStabilityFreezesProminenceAfterFirstRichPaintAndResetsCleanly() {
        val stability = AmbientStability()
        val rich = Place("p-1", "Café Louvre", prague, "google", category = "cafe", rating = 4.6, reviewCount = 4200)
        val initial = stability.prominenceOf(rich)
        stability.remember(listOf(rich))

        // Subsequent degraded fetch with fewer/missing reviews must keep frozen prominence
        val degraded = rich.copy(rating = null, reviewCount = null)
        assertEquals(initial, stability.prominenceOf(degraded), 0.0001)

        // Resetting (e.g. after panning to another town) allows fresh calculation
        stability.reset()
        assertTrue(stability.prominenceOf(degraded) < initial)
    }

    @Test fun velaSortKeyPrioritizesHigherProminenceThenIndex() {
        val high = AmbientPlaces.velaSortKey(prominence = 7.5, index = 12)
        val mid = AmbientPlaces.velaSortKey(prominence = 4.0, index = 0)
        val tieA = AmbientPlaces.velaSortKey(prominence = 4.0, index = 1)
        val tieB = AmbientPlaces.velaSortKey(prominence = 4.0, index = 2)
        assertTrue(high < mid)
        assertTrue(mid < tieA)
        assertTrue(tieA < tieB)
    }

    @Test fun mapDeclutterHidesCzechDiacriticAndLegalSuffixTwinsAndPreservesUnmatched() {
        val google = listOf(
            MapDeclutter.VisiblePin(
                id = "g1",
                rawName = "Kavárna Slavia - Praha 1",
                location = LatLng(50.0812, 14.4136),
                screenX = 200.0,
                screenY = 300.0,
                category = "cafe",
            ),
            MapDeclutter.VisiblePin(
                id = "g2",
                rawName = "ORLEN Benzina",
                location = LatLng(50.0900, 14.4300),
                screenX = 500.0,
                screenY = 300.0,
                category = "gas_station",
                isFuel = true,
            ),
        )
        val osm = listOf(
            MapDeclutter.VisiblePin(
                id = null,
                rawName = "Kavarna Slavia s.r.o.",
                location = LatLng(50.0813, 14.4137),
                screenX = 204.0,
                screenY = 302.0,
                category = "cafe",
                allNames = listOf("Kavarna Slavia s.r.o.", "Café Slavia"),
            ),
            MapDeclutter.VisiblePin(
                id = null,
                rawName = "Čerpací stanice",
                location = LatLng(50.0901, 14.4301),
                screenX = 505.0,
                screenY = 302.0,
                category = "fuel",
                isFuel = true,
            ),
            MapDeclutter.VisiblePin(
                id = null,
                rawName = "Lékárna U Zlatého Lva",
                location = LatLng(50.0850, 14.4200),
                screenX = 350.0,
                screenY = 420.0,
                category = "pharmacy",
            ),
        )

        val result = MapDeclutter.hideOpenTwins(osm, google, MapPoiDensity.MORE)
        assertEquals(2, result.matchedCount)
        assertTrue("kavarna slavia s.r.o." in result.hiddenOsmNames)
        assertTrue("café slavia" in result.hiddenOsmNames)
        assertTrue("čerpací stanice" in result.hiddenOsmNames)
        assertFalse("lékárna u zlatého lva" in result.hiddenOsmNames)
        assertTrue(result.osmFillInRecommended)
    }

    @Test fun mapDeclutterOsmFillInRespectsDensityBudgets() {
        assertTrue(MapDeclutter.osmFillIn(visibleGoogleCount = 3, density = MapPoiDensity.LESS))
        assertFalse(MapDeclutter.osmFillIn(visibleGoogleCount = 10, density = MapPoiDensity.LESS))
        assertTrue(MapDeclutter.osmFillIn(visibleGoogleCount = 20, density = MapPoiDensity.BALANCED))
        assertFalse(MapDeclutter.osmFillIn(visibleGoogleCount = 35, density = MapPoiDensity.BALANCED))
        assertTrue(MapDeclutter.osmFillIn(visibleGoogleCount = 80, density = MapPoiDensity.MORE))
    }

    @Test fun openMapStyleAppliesZoomTieredBudgetsAndOverlapExpression() {
        val smartFilter = OpenMapStyle.filter(
            groups = setOf(OpenPlaceGroup.FOOD),
            hiddenNames = emptySet(),
            density = MapPoiDensity.MORE,
            osmFillIn = true,
        )
        assertTrue("step" in smartFilter && "rank" in smartFilter)
        assertEquals("""["step",["zoom"],false,19.0,true]""", KiteMap.ambientIconAllowOverlap(MapPoiDensity.MORE))
        assertEquals("""["step",["zoom"],false,19.5,true]""", KiteMap.ambientIconAllowOverlap(MapPoiDensity.BALANCED))
        assertEquals("""["step",["zoom"],false,20.0,true]""", KiteMap.ambientIconAllowOverlap(MapPoiDensity.LESS))
    }
}
