package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MapResultAndWarningTests {
    @Test fun resultGroupsSplitWhenZoomedAndKeepSelectedPinVisible() {
        val points = listOf(LatLng(49.0, 17.0), LatLng(49.0, 17.0004), LatLng(49.0, 17.001))
        assertEquals(listOf(0, 2), ResultPinClusters.group(points, 12, keepVisible = 1).single().indices)
        assertTrue(ResultPinClusters.group(points, ResultPinClusters.DETAIL_ZOOM).isEmpty())
        val expansion = ResultPinClusters.expansionZoom(points, 12.6)
        assertTrue(expansion > 12.6)
        assertTrue(ResultPinClusters.group(points, expansion.toInt()).none { it.indices.size == points.size })
    }

    @Test fun nearbyDifferentForecourtsRemainSeparateResults() {
        val east = Place("east", "Shell", LatLng(49.0, 17.0), "google")
        val west = east.copy(id = "west", location = LatLng(49.0, 17.0008))
        val same = east.copy(id = "osm", source = "osm", location = LatLng(49.0, 17.0001))
        assertFalse(east.sameResult(west))
        assertTrue(east.sameResult(same))
    }

    @Test fun wildlifeWarningUsesTheMappedDirectionAndLength() {
        val data = """
            {"elements":[
              {"type":"node","id":10,"lat":49,"lon":17.001,"tags":{"traffic_sign":"CZ:A14;CZ:E4[3 km]","direction":"270"}}
            ]}
        """.trimIndent().encodeToByteArray()
        val signs = Overpass.parseRoadControls(data)
        val route = listOf(LatLng(49.0, 17.0), LatLng(49.0, 17.002))
        val warning = Overpass.projectControls(signs, route).single()
        assertEquals(Overpass.ControlKind.WILDLIFE, warning.kind)
        assertEquals(3_000.0, warning.sectionMeters)
        assertTrue(Overpass.projectControls(signs, route.asReversed()).isEmpty())
    }
    @Test fun physicalSpeedHumpAppearsOnlyOnItsRoad() {
        val data = """
            {"elements":[
              {"type":"node","id":11,"lat":49,"lon":17.001,"tags":{"traffic_calming":"hump"}}
            ]}
        """.trimIndent().encodeToByteArray()
        val signs = Overpass.parseRoadControls(data)
        val route = listOf(LatLng(49.0, 17.0), LatLng(49.0, 17.002))
        assertEquals(Overpass.ControlKind.BUMP, Overpass.projectControls(signs, route).single().kind)
        assertTrue(Overpass.projectControls(signs, route.map { it.copy(lat = it.lat + 0.00009) }).isEmpty())
    }

    @Test fun globalOsmHazardAndEuropeanWarningSignsAreParsed() {
        val data = """
            {"elements":[
              {"type":"node","id":20,"lat":49.0,"lon":17.001,"tags":{"hazard":"animal_crossing"}},
              {"type":"node","id":21,"lat":49.0,"lon":17.003,"tags":{"hazard":"slippery_road"}},
              {"type":"node","id":22,"lat":49.0,"lon":17.005,"tags":{"traffic_sign":"DE:123"}},
              {"type":"node","id":23,"lat":49.0,"lon":17.007,"tags":{"hazard":"children"}},
              {"type":"node","id":24,"lat":49.0,"lon":17.009,"tags":{"traffic_sign":"SK:A6a"}}
            ]}
        """.trimIndent().encodeToByteArray()
        val signs = Overpass.parseRoadControls(data)
        val route = listOf(LatLng(49.0, 17.0), LatLng(49.0, 17.012))
        val kinds = Overpass.projectControls(signs, route).map { it.kind }
        assertEquals(
            listOf(
                Overpass.ControlKind.WILDLIFE,
                Overpass.ControlKind.SLIPPERY,
                Overpass.ControlKind.ROADWORKS,
                Overpass.ControlKind.CHILDREN,
                Overpass.ControlKind.NARROW,
            ),
            kinds,
        )
    }
}
