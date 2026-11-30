package app.kite

import app.kite.core.LatLng
import app.kite.core.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapControlsLayoutTests {
    @Test fun browseAndNavigationLayoutsRoundTripAndSnapEdges() {
        val browse = MapControlsLayout.defaultBrowse()
            .withAdded(MapControlId.ZOOM_IN, MapControlMode.BROWSE)
            .withMoved(MapControlId.ZOOM_IN, 0.05f, 0.42f, snapEdges = true)
            .withRemoved(MapControlId.PARKING)
        assertTrue(MapControlId.ZOOM_IN in browse)
        assertFalse(MapControlId.PARKING in browse)
        assertEquals(0f, browse.get(MapControlId.ZOOM_IN)!!.x, 0.001f)
        // Horizontally aligns cleanly with MAP_LOOK (y = 0.43f) on the opposite rail.
        assertEquals(0.43f, browse.get(MapControlId.ZOOM_IN)!!.y, 0.001f)

        val decodedBrowse = MapControlsLayout.decode(browse.encode(), MapControlMode.BROWSE)
        assertEquals(browse, decodedBrowse)

        val nav = MapControlsLayout.defaultNavigation()
            .withAdded(MapControlId.LAYERS, MapControlMode.NAVIGATION)
            .withMoved(MapControlId.LAYERS, 0.94f, 0.15f, snapEdges = true)
        assertTrue(MapControlId.LAYERS in nav)
        assertEquals(1f, nav.get(MapControlId.LAYERS)!!.x, 0.001f)
        assertEquals(nav, MapControlsLayout.decode(nav.encode(), MapControlMode.NAVIGATION))
    }

    @Test fun editorAutoAlignSpacesColumnsEvenlyAndSnapsMidpoint() {
        val messy = MapControlsLayout(
            listOf(
                PlacedMapControl(MapControlId.LAYERS, 0.92f, 0.10f),
                PlacedMapControl(MapControlId.COMPASS, 0.88f, 0.50f),
                PlacedMapControl(MapControlId.MY_LOCATION, 0.95f, 0.88f),
            )
        )
        // Snapping near the midpoint (0.30f) between LAYERS (0.10f) and COMPASS (0.50f) locks dead center.
        val snap = messy.snapPosition(MapControlId.MAP_LOOK, 0.95f, 0.31f)
        assertEquals(1f, snap.x, 0.001f)
        assertEquals(0.30f, snap.y, 0.001f)

        val aligned = messy.withAlignedColumns()
        val ys = aligned.items.map { it.y }
        assertTrue(aligned.items.all { it.x == 1f })
        assertEquals(ys[1] - ys[0], ys[2] - ys[1], 0.001f)
        assertEquals(0.5f, ys[1], 0.001f)
    }

    @Test fun allDarkMapThemesUseClassicHorizonLut() {
        for ((name, palette) in MapPalette.night) {
            assertTrue("Expected $name to use Classic Horizon LUT", palette.horizon)
        }
    }

    @Test fun osmSuppressionExtractsNormalizedAndShortNames() {
        val places = listOf(
            Place("1", "Kavárna U Náměstí - Centrum", LatLng(49.9, 17.9), "google", category = "Cafe"),
            Place("2", "BILLA", LatLng(49.9, 17.9), "google", category = "Supermarket"),
        )
        val suppressed = AmbientPlaces.osmSuppressionNames(places)
        assertTrue("kavárna u náměstí - centrum" in suppressed)
        assertTrue("kavárna u náměstí" in suppressed)
        assertTrue("billa" in suppressed)
    }
}
