package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class EntranceAndTunnelTests {
    @Test fun followsTheMappedTunnelButNotTheRoadCrossingIt() {
        val route = listOf(LatLng(49.6, 17.25), LatLng(49.6, 17.26))
        val tunnel = listOf(LatLng(49.6, 17.252), LatLng(49.6, 17.255))
        val crossing = listOf(LatLng(49.599, 17.256), LatLng(49.601, 17.256))
        val parallel = listOf(LatLng(49.6004, 17.251), LatLng(49.6004, 17.258))
        val spans = TunnelSections.match(route, listOf(crossing, parallel, tunnel))
        val span = spans.single()
        assertTrue(span.start in 135.0..155.0)
        assertTrue(span.endInclusive in 345.0..375.0)
        assertTrue(TunnelSections.match(route, listOf(crossing, parallel)).isEmpty())
    }

    @Test fun walkingUsesAPublicDoorAttachedToTheSelectedBuilding() {
        val place = Place("osm:100", "Café", LatLng(49.6002, 17.2502), "osm")
        val response = """
            {"elements":[
                {"type":"way","id":100,"tags":{"building":"yes","name":"Café"},"nodes":[1,2,3,4,1],"geometry":[
                    {"lat":49.6000,"lon":17.2500},{"lat":49.6000,"lon":17.2504},
                    {"lat":49.6004,"lon":17.2504},{"lat":49.6004,"lon":17.2500},
                    {"lat":49.6000,"lon":17.2500}]},
                {"type":"node","id":1,"lat":49.6000,"lon":17.2500,"tags":{"entrance":"main","access":"private"}},
                {"type":"node","id":2,"lat":49.6000,"lon":17.2504,"tags":{"entrance":"main"}},
                {"type":"node","id":5,"lat":49.6002,"lon":17.2502,"tags":{"entrance":"main"}}
            ]}
        """.trimIndent().encodeToByteArray()
        assertEquals(LatLng(49.6, 17.2504), ArrivalHelp.parseWalkingEntrance(response, place))
        val outside = place.copy(location = LatLng(49.59995, 17.2504))
        assertEquals(LatLng(49.6, 17.2504), ArrivalHelp.parseWalkingEntrance(response, outside))
        assertEquals(null, ArrivalHelp.parseWalkingEntrance(response, outside.copy(name = "Other venue")))
        val other = place.copy(location = LatLng(49.601, 17.251))
        assertEquals(null, ArrivalHelp.parseWalkingEntrance(response, other))
    }

    @Test fun czechOpeningStatusesStillDriveTheOpenNowFilter() {
        assertTrue(assertNotNull(SearchParser.openNow("Otevřeno ⋅ Zavírá v 20:00")))
        assertFalse(assertNotNull(SearchParser.openNow("Zavřeno ⋅ Otevírá zítra")))
    }
}
