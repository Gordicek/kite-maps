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
            .withMoved(MapControlId.ZOOM_IN, 0.05f, 0.37f, snapEdges = true)
            .withRemoved(MapControlId.PARKING)
        assertTrue(MapControlId.ZOOM_IN in browse)
        assertFalse(MapControlId.PARKING in browse)
        assertEquals(0f, browse.get(MapControlId.ZOOM_IN)!!.x, 0.001f)
        // Horizontally aligns cleanly with MAP_LOOK (y = 0.376f) on the opposite rail.
        assertEquals(0.376f, browse.get(MapControlId.ZOOM_IN)!!.y, 0.001f)

        val decodedBrowse = MapControlsLayout.decode(browse.encode(), MapControlMode.BROWSE)
        assertEquals(browse, decodedBrowse)

        val navDrive = MapControlsLayout.defaultNavigation(MapControlMode.NAV_DRIVE)
            .withAdded(MapControlId.SHARE_ETA, MapControlMode.NAV_DRIVE)
            .withMoved(MapControlId.SHARE_ETA, 0.04f, 0.15f, snapEdges = true)
        assertTrue(MapControlId.SHARE_ETA in navDrive)
        assertTrue(MapControlId.SPEEDOMETER in navDrive)
        assertEquals(0f, navDrive.get(MapControlId.SPEEDOMETER)!!.x, 0.001f)
        assertEquals(1f, navDrive.get(MapControlId.VOICE)!!.x, 0.001f)
        assertEquals(0f, navDrive.get(MapControlId.SHARE_ETA)!!.x, 0.001f)
        assertEquals(navDrive, MapControlsLayout.decode(navDrive.encode(), MapControlMode.NAV_DRIVE))

        val navBike = MapControlsLayout.defaultNavigation(MapControlMode.NAV_BIKE)
        val navWalk = MapControlsLayout.defaultNavigation(MapControlMode.NAV_WALK)
        assertTrue(MapControlId.SHARE_ETA in navBike)
        assertTrue(MapControlId.SPEEDOMETER in navBike)
        assertTrue(MapControlId.SHARE_ETA in navWalk)
        assertTrue(MapControlId.SPEEDOMETER in navWalk)
        assertEquals(navBike, MapControlsLayout.decode(navBike.encode(), MapControlMode.NAV_BIKE))
        assertEquals(navWalk, MapControlsLayout.decode(navWalk.encode(), MapControlMode.NAV_WALK))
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
