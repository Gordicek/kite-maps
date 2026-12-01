package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GpxParserTests {
    @Test fun parsesTrackAndBuildsTurnByTurnRoute() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1">
              <trk>
                <name>Jizerská magistrála</name>
                <trkseg>
                  <trkpt lat="50.8000" lon="15.1000"></trkpt>
                  <trkpt lat="50.8050" lon="15.1000"></trkpt>
                  <trkpt lat="50.8050" lon="15.1080"></trkpt>
                  <trkpt lat="50.8100" lon="15.1080"></trkpt>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent()
        val parsed = GpxParser.parse(gpx)
        assertNotNull(parsed)
        assertEquals("Jizerská magistrála", parsed.name)
        assertEquals(4, parsed.points.size)
        val route = GpxParser.toRoute(parsed, TravelMode.BIKE)
        assertEquals("gpx", route.source)
        assertEquals(TravelMode.BIKE, route.mode)
        assertTrue(route.distanceMeters > 1200.0)
        assertEquals(ManeuverType.DEPART, route.maneuvers.first().type)
        assertEquals(ManeuverType.ARRIVE, route.maneuvers.last().type)
        assertTrue(route.maneuvers.any { it.type == ManeuverType.TURN_RIGHT || it.type == ManeuverType.TURN_LEFT })
    }

    @Test fun parsesRoutePointsAndRejectsEmptyGpx() {
        val gpx = """
            <gpx version="1.1">
              <rte><name>Morning walk</name>
                <rtept lat="49.5938" lon="17.2509" />
                <rtept lat="49.5960" lon="17.2530" />
              </rte>
            </gpx>
        """.trimIndent()
        val parsed = GpxParser.parse(gpx)
        assertNotNull(parsed)
        assertEquals("Morning walk", parsed.name)
        assertEquals(2, parsed.points.size)
        assertNull(GpxParser.parse("<gpx><trk><trkseg><trkpt lat=\"49.5\" lon=\"17.2\"/></trkseg></trk></gpx>"))
    }
}
