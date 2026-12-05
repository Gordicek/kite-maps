package app.kite

import app.kite.core.LatLng
import org.junit.Test
import org.maplibre.geojson.LineString
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OutdoorRouteTilesTests {
    @Test fun waymarkedGeometryAndShieldsBecomeNativeCoordinatesAndLabels() {
        val body = """
            {"type":"FeatureCollection","features":[
                {"type":"Feature","properties":{"type":"way","shields":["ref_REG_0036003000320039"]},
                 "geometry":{"type":"LineString","coordinates":[[1922437.645812366,6464500.767044852],[1922400,6464502]]}},
                {"type":"Feature","properties":{"type":"way","shields":["kct_REG_blue-major"]},
                 "geometry":{"type":"MultiLineString","coordinates":[[[1922400,6464502],[1922430,6464550]]]}}
            ]}
        """.trimIndent()
        val features = OutdoorRouteTiles.parse(body.toByteArray()).orEmpty()
        assertEquals(2, features.size)
        assertEquals("6029", features.first().getStringProperty("label"))
        val point = (features.first().geometry() as LineString).coordinates().first()
        assertTrue(point.longitude() in 17.2..17.4)
        assertTrue(point.latitude() in 50.0..50.2)
        assertEquals("blue", features.last().getStringProperty("trailColor"))
        assertNull(features.last().getStringProperty("label"))
    }

    @Test fun onlyLocalTilesAreLoadedAroundTheVisibleViewport() {
        val center = LatLng(50.083, 17.235)
        val local = listOf(LatLng(50.07, 17.21), LatLng(50.07, 17.25), LatLng(50.10, 17.25), LatLng(50.10, 17.21))
        assertTrue(OutdoorRouteTiles.Tile(2244, 1387) in OutdoorRouteTiles.covering(center, local))
        assertTrue(OutdoorRouteTiles.covering(center, local.map { LatLng(it.lat * 0.6, it.lng * 0.6) }).isEmpty())
    }
}
