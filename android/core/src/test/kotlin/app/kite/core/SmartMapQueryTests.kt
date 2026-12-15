package app.kite.core

import kotlin.test.*
import org.junit.Test

class SmartMapQueryTests {
    @Test fun inflectedCzechQuery() {
        val q = SmartMapQuery.parse("Najdi mi nejbližší otevřenou lékárnu v Opavě")
        assertTrue(q.open && q.nearest)
        assertEquals("lékárna", q.term)
        assertEquals("Opava", q.town)
    }
    @Test fun queryEndingInTown() {
        assertEquals(SmartMapQuery("pizza", town = "Olomouc"), SmartMapQuery.parse("pizza Olomouc"))
        assertEquals(SmartMapQuery("pizza", town = "Sacramento"), SmartMapQuery.parse("pizza Sacramento"))
        assertEquals("Olomouc", SmartMapQuery.parse("Nejlepší kavárna v Olomouci").town)
    }
    @Test fun preserveAddresses() {
        for (input in listOf("Opavská 23", "U Tří růží", "Praha 6", "Open Air", "KFC", "V Jámě 3"))
            assertEquals(SmartMapQuery(input), SmartMapQuery.parse(input))
    }
    @Test fun stackModifiers() {
        assertEquals(SmartMapQuery("pub with food", rated = true, open = true),
            SmartMapQuery.parse("good pub with food open now"))
        assertTrue(SmartMapQuery.parse("levné parkování").cheap)
    }
    @Test fun nearbyAndMultiwordTown() {
        assertEquals(SmartMapQuery("pizza", nearest = true), SmartMapQuery.parse("pizza u mě"))
        assertEquals(SmartMapQuery("lékárna", open = true, nearest = true),
            SmartMapQuery.parse("Najdi otevřenou lékárnu v mém okolí"))
        assertEquals(SmartMapQuery("coffee", nearest = true), SmartMapQuery.parse("coffee near me"))
        assertEquals("Branka u Opavy", SmartMapQuery.parse("pizza Branka u Opavy").town)
        assertEquals(SmartMapQuery("Olomouc, 779 00"), SmartMapQuery.parse("Olomouc, 779 00"))
    }
    @Test fun orderBranchesOnly() {
        val center = LatLng(49.9,17.9)
        val far = Place("1", "Lidl Ostrava", LatLng(49.82,18.3), "osm")
        val unrelated = Place("2","Penzion",center,"osm")
        val near = Place("3","Lidl",center,"osm")
        assertEquals(listOf(near, unrelated, far), SmartMapQuery.branchesFirst("Lidl", center, listOf(far, unrelated, near)))
    }
    @Test fun keepMultimodalStopMetadata() {
        val modes = setOf(TransitLeg.Vehicle.BUS, TransitLeg.Vehicle.TRAM)
        val stop = Transitous.Stop("abcd", null, "Divadlo", LatLng(49.9,17.9), modes)
        assertEquals(modes, Transitous.mapStopPlaces(listOf(stop)).single().transitModes)
    }
}
