package app.kite

import app.kite.core.LatLng
import app.kite.core.Maneuver
import app.kite.core.ManeuverType
import app.kite.core.Lane
import app.kite.core.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapControlsLayoutTests {
    @Test fun laneAdviceRequiresConsistentMarkedLanesForThisTurn() {
        val turn = Maneuver(ManeuverType.TURN_RIGHT, "Right", LatLng(49.6, 17.2), 80.0, 20.0)
        turn.laneHint = "Use the left lane"
        assertEquals(null, LaneGuide.lanes(turn, false))
        val straight = Lane(listOf("straight"), false)
        val right = Lane(listOf("right"), true)
        turn.lanes = listOf(straight, right)
        assertEquals("Right lane", LaneGuide.lanes(turn, false)?.second)
        turn.type = ManeuverType.TURN_LEFT
        assertEquals(null, LaneGuide.lanes(turn, false))
        turn.type = ManeuverType.TURN_RIGHT
        for (invalid in listOf(listOf(right, straight, right), listOf(right, right), List(6) { straight } + right,
            listOf(straight, Lane(listOf("none"), true)), listOf(straight, straight))) {
            turn.lanes = invalid
            assertEquals(null, LaneGuide.lanes(turn, false))
        }
        turn.type = ManeuverType.ROUNDABOUT
        turn.lanes = listOf(straight, right)
        assertEquals(null, LaneGuide.lanes(turn, true))
    }

    @Test fun browseAndNavigationLayoutsRoundTripAndSnapEdges() {
        val browse = MapControlsLayout.defaultBrowse()
            .withAdded(MapControlId.ZOOM_IN, MapControlMode.BROWSE)
            .withMoved(MapControlId.ZOOM_IN, 0.05f, 0.37f, snapEdges = true)
            .withRemoved(MapControlId.PARKING)
        assertTrue(MapControlId.ZOOM_IN in browse)
        assertFalse(MapControlId.PARKING in browse)
        // Free placement preserves exact dropped coordinates without teleporting.
        assertEquals(0.05f, browse.get(MapControlId.ZOOM_IN)!!.x, 0.001f)
        assertEquals(0.37f, browse.get(MapControlId.ZOOM_IN)!!.y, 0.001f)
        val snapped = browse.snapPosition(MapControlId.ZOOM_IN, 0.05f, 0.37f)
        assertEquals(0f, snapped.x, 0.001f)
        assertEquals(0.376f, snapped.y, 0.001f)

        val decodedBrowse = MapControlsLayout.decode(browse.encode(), MapControlMode.BROWSE)
        assertEquals(browse, decodedBrowse)

        val navDrive = MapControlsLayout.defaultNavigation(MapControlMode.NAV_DRIVE)
            .withAdded(MapControlId.SHARE_ETA, MapControlMode.NAV_DRIVE)
            .withMoved(MapControlId.SHARE_ETA, 0.04f, 0.15f, snapEdges = true)
        assertTrue(MapControlId.SHARE_ETA in navDrive)
        assertTrue(MapControlId.SPEEDOMETER in navDrive)
        assertEquals(0f, navDrive.get(MapControlId.SPEEDOMETER)!!.x, 0.001f)
        assertEquals(1f, navDrive.get(MapControlId.VOICE)!!.x, 0.001f)
        assertEquals(0.04f, navDrive.get(MapControlId.SHARE_ETA)!!.x, 0.001f)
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
        // Top cluster (LAYERS + COMPASS) is evenly spaced starting from top anchor, while bottom-anchored MY_LOCATION stays at the bottom.
        assertEquals(MapControlsLayout.EQUAL_STEP_Y, ys[1] - ys[0], 0.001f)
        assertTrue(ys[2] >= 0.76f)
    }

    @Test fun classicDarkUsesHorizonLutAndCustomDarkThemesAreBrightAndReadable() {
        val classic = MapPalette.night.getValue("Kite Standard")
        assertTrue(classic.horizon)
        assertEquals(MapPalette.horizonNight, classic)

        fun rgb(hex: String): Triple<Int, Int, Int> {
            val v = hex.removePrefix("#").toInt(16)
            return Triple((v shr 16) and 0xFF, (v shr 8) and 0xFF, v and 0xFF)
        }
        fun luma(hex: String): Double {
            val (r, g, b) = rgb(hex)
            return (r + g + b) / 3.0
        }

        for ((name, palette) in MapPalette.night) {
            if (name == "Kite Standard") continue
            assertFalse("Expected custom dark theme $name to disable Horizon LUT flattening", palette.horizon)
            val landLuma = luma(palette[MapColor.LAND])
            assertTrue("Expected $name land ($landLuma) in calm readable dark band", landLuma in 26.0..52.0)
            val (pr, pg, pb) = rgb(palette[MapColor.PARKS])
            assertTrue("Expected $name parks to read clearly as green fields", pg > pr && pg > pb)
            assertTrue(
                "Expected $name streets to stand out clearly from land",
                luma(palette[MapColor.STREETS]) >= landLuma + 22.0,
            )
            val albedo = luma(palette.mapboxColor(MapColor.LAND, dark = true))
            assertTrue("Expected $name Mapbox night land albedo ($albedo) to match Kite Standard brightness band", albedo in 125.0..205.0)
        }
    }

    @Test fun fitBoundsMathFramesViennaCenterAccurately() {
        val vienna = MapCam.fitBoundsMath(
            south = 48.1179069,
            west = 16.1818310,
            north = 48.3226679,
            east = 16.5775132,
            widthDp = 411f,
            heightDp = 860f,
            paddingDp = intArrayOf(40, 130, 40, 380),
            marginZoom = 0.25,
        )
        assertEquals(48.220, vienna.center.lat, 0.01)
        assertEquals(16.380, vienna.center.lng, 0.01)
        assertTrue("Expected city-level zoom for Vienna, got ${vienna.zoom}", vienna.zoom in 8.0..10.5)
    }

    @Test fun ambientDotFadePersistsAcrossAllZoomsWithAscendingStops() {
        val stopRegex = Regex("""\["zoom"\],([0-9.]+),0\.0,([0-9.]+),0\.92\]""")
        for (density in MapPoiDensity.entries) {
            val expr = KiteMap.ambientDotFade(density)
            val match = stopRegex.find(expr)
            assertTrue("Unexpected persistent ambientDotFade shape for $density: $expr", match != null)
            val stops = (1..2).map { match!!.groupValues[it].toDouble() }
            assertEquals(density.dotMinZoom, stops[0], 0.0001)
            assertTrue("Expected strictly increasing stops for $density: $stops", stops[0] < stops[1])
            assertEquals("Dots must remain active at all zooms underneath pins", 24.0, density.dotMaxZoom, 0.0001)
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

    @Test fun laneGuideBannerAdviceFormatsEnglishAndCzechCleanly() {
        fun lane(valid: Boolean) = app.kite.core.Lane(listOf("straight"), valid)
        val leftOne = listOf(lane(true), lane(false), lane(false))
        val rightTwo = listOf(lane(false), lane(true), lane(true))
        val middleOne = listOf(lane(false), lane(true), lane(false))
        val middleTwo = listOf(lane(false), lane(true), lane(true), lane(false))
        val all = listOf(lane(true), lane(true))

        assertEquals("Use the left lane", LaneGuide.bannerAdvice(leftOne, czech = false))
        assertEquals("Použijte levý pruh", LaneGuide.bannerAdvice(leftOne, czech = true))
        assertEquals("Use the 2 right lanes", LaneGuide.bannerAdvice(rightTwo, czech = false))
        assertEquals("Použijte 2 pravé pruhy", LaneGuide.bannerAdvice(rightTwo, czech = true))
        assertEquals("Use the middle lane", LaneGuide.bannerAdvice(middleOne, czech = false))
        assertEquals("Použijte prostřední pruh", LaneGuide.bannerAdvice(middleOne, czech = true))
        assertEquals("Use the middle lanes", LaneGuide.bannerAdvice(middleTwo, czech = false))
        assertEquals("Použijte prostřední pruhy", LaneGuide.bannerAdvice(middleTwo, czech = true))
        assertEquals("Use any lane", LaneGuide.bannerAdvice(all, czech = false))
        assertEquals("Použijte libovolný pruh", LaneGuide.bannerAdvice(all, czech = true))
    }

    @Test fun horizonRoadAndPerspectiveStylesHaveValidLabels() {
        assertEquals(GuidanceCardStyle.HORIZON_ROAD, GuidanceCardStyle.valueOf("HORIZON_ROAD"))
        assertEquals(LaneArrowStyle.PERSPECTIVE, LaneArrowStyle.valueOf("PERSPECTIVE"))
        assertTrue(GuidanceCardStyle.HORIZON_ROAD.label.isNotBlank())
        assertTrue(GuidanceCardStyle.HORIZON_ROAD.csLabel.isNotBlank())
        assertTrue(LaneArrowStyle.PERSPECTIVE.label.isNotBlank())
        assertTrue(LaneArrowStyle.PERSPECTIVE.csLabel.isNotBlank())
    }
}
