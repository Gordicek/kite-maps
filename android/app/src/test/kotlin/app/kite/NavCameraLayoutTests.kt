package app.kite

import app.kite.core.LatLng
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

class NavCameraLayoutTests {
    @Test fun drivingCameraKeepsTheInitialAnchorWhileItTilts() {
        val target = 52.0
        assertEquals(0.0, NavGlide.easePitch(0.0, target, 0.0, takingOff = true))
        val firstFrame = NavGlide.easePitch(0.0, target, 1.0 / 60, takingOff = true)
        assertTrue(firstFrame in 1.0..3.0)
        val tilted = (1..90).fold(0.0) { pitch, _ ->
            NavGlide.easePitch(pitch, target, 1.0 / 60, takingOff = true)
        }
        assertTrue(tilted in 50.0..<target)
        assertTrue(NavGlide.easePitch(tilted, 0.0, 1.0 / 60, takingOff = false) < tilted)
    }

    @Test fun routePlannerPeekFitsTheModeTabsAndLeavesASeparateHalfStop() {
        for ((height, header) in listOf(800f to 235f, 540f to 245f, 360f to 240f)) {
            val (peek, half) = app.kite.ui.roadPlannerStops(height, header, 85f)
            assertEquals(header, peek)
            assertTrue(peek < half && half < height - 85f)
        }
    }

    @Test fun openingAPlaceHasABoundedTransition() {
        assertEquals(420, MapCam.placeDuration(0.0, 0.0))
        assertTrue(MapCam.placeDuration(1000.0, 1.0) > MapCam.placeDuration(100.0, 0.0))
        assertEquals(1280, MapCam.placeDuration(5_000_000.0, 11.0))
    }

    @Test fun drivingCameraKeepsARenderableViewportOnShortScreens() {
        for (height in listOf(160f, 320f, 480f, 499f, 500f, 540f, 567f, 800f)) {
            val top = NavGlide.topInset(height)
            val bottom = NavGlide.bottomInset(height)
            assertTrue(height - top - bottom >= 48f, "No usable viewport at ${height}dp")
            assertEquals(top + (height - top - bottom) / 2f, NavGlide.carY(height), absoluteTolerance = 0.001f)
        }
    }

    @Test fun northUpKeepsTheVehicleAtTheCenterOfTheAdjustedViewport() {
        val height = 540f
        val bottom = NavGlide.bottomInset(height)
        assertEquals((height - bottom) / 2f, NavGlide.carY(height, north = 1f))
        assertTrue(NavGlide.carY(height, north = 1f) < NavGlide.carY(height))
    }

    @Test fun animatedNavigationStartsAtGuidanceScale() {
        assertEquals(320.0, NavGlide.entryAcross(320.0, progress = 1.0))
        assertEquals(486.4, NavGlide.entryAcross(320.0, progress = 0.0), 0.01)
        assertEquals(403.2, NavGlide.entryAcross(320.0, progress = 0.5), 0.01)
        assertEquals(1020.0, NavGlide.entryAcross(700.0, progress = 0.0))
    }

    @Test fun longNavigationEntryHasTimeToEaseIntoPitch() {
        val short = NavGlide.entryDurationMs(8_000.0)
        val long = NavGlide.entryDurationMs(124_000.0)
        assertEquals(950L, short)
        assertEquals(1600L, long)
        assertEquals(NavGlide.entryEase(0.5), NavGlide.entryTiltWeight(0.5, short))
        assertTrue(NavGlide.entryTiltWeight(0.5, long) < NavGlide.entryEase(0.5))
        assertEquals(1.0, NavGlide.entryTiltWeight(1.0, long))
    }

    @Test fun aLongRouteStartsAtStreetLevelEvenBeforeTheTilt() {
        val arrow = LatLng(49.592, 17.252)
        val firstZoom = MapCam.zoomFor(NavGlide.entryAcross(350.0, progress = 0.0), arrow.lat, 400f) + 0.45
        assertTrue(firstZoom in 15.0..18.0)
        assertFalse(NavGlide.isNearGuidanceCamera(arrow, arrow, 8.0, firstZoom))
        assertEquals(0.0, NavGlide.entryTiltWeight(0.0, NavGlide.entryDurationMs(124_000.0)))
    }

    @Test fun flyoverTravelsFromTheActualMapToTheArrowAcrossTheDateLine() {
        val start = LatLng(49.0, 179.0)
        val arrow = LatLng(50.0, -179.0)
        assertEquals(start, NavGlide.entryCenter(start, arrow, NavGlide.entryEase(0.0)))
        assertEquals(LatLng(49.5, -180.0), NavGlide.entryCenter(start, arrow, NavGlide.entryEase(0.5)))
        assertEquals(arrow, NavGlide.entryCenter(start, arrow, NavGlide.entryEase(1.0)))
    }

    @Test fun startupRejectsAnOldPreviewCenterOrZoom() {
        val fix = LatLng(49.592, 17.252)
        val routeOverview = LatLng(49.604, 17.285)
        assertFalse(NavGlide.isNearGuidanceCamera(routeOverview, fix, 17.0, 17.0))
        assertFalse(NavGlide.isNearGuidanceCamera(fix, fix, 12.0, 17.0))
        assertTrue(NavGlide.isNearGuidanceCamera(fix.copy(lat = 49.592003), fix, 17.02, 17.0))
    }

    @Test fun rendererOneFrameBehindDoesNotTriggerASecondCameraTakeover() {
        val fix = LatLng(49.592, 17.252)
        assertTrue(NavGlide.isNearGuidanceCamera(fix.copy(lat = 49.592075), fix, 16.86, 17.0))
        assertFalse(NavGlide.isNearGuidanceCamera(fix.copy(lat = 49.593), fix, 16.86, 17.0))
        assertFalse(NavGlide.isNearGuidanceCamera(fix, fix, 16.5, 17.0))
    }

    @Test fun nativeArrowMustProjectIntoThePaddedViewport() {
        val insets = doubleArrayOf(0.0, 450.0, 0.0, 150.0)
        assertTrue(NavGlide.matchesArrowPosition(200.0, 550.0, 400, 800, insets, 10.0))
        assertFalse(NavGlide.matchesArrowPosition(200.0, 400.0, 400, 800, insets, 10.0))
        assertFalse(NavGlide.matchesArrowPosition(-1.0, -1.0, 400, 800, insets, 10.0))
    }

    @Test fun guidanceStartsFromRecentAndUsableLocationOnly() {
        assertTrue(NavGlide.canStartGuidance(ageMs = 400, accuracy = 28.0))
        assertTrue(NavGlide.canStartGuidance(ageMs = 35_000, accuracy = 8.0))
        assertFalse(NavGlide.canStartGuidance(ageMs = 35_000, accuracy = 85.0))
        assertFalse(NavGlide.canStartGuidance(ageMs = 60_001, accuracy = 4.0))
        assertFalse(NavGlide.canStartGuidance(ageMs = 400, accuracy = 1_200.0))
    }

    @Test fun freshGpsReanchorsTheArrowAfterStartingWithACachedLocation() {
        assertFalse(NavGlide.reliableFix(ageMs = 90_000, accuracy = 8.0))
        assertFalse(NavGlide.reliableFix(ageMs = 600, accuracy = 1_000.0))
        assertTrue(NavGlide.reliableFix(ageMs = 600, accuracy = 8.0))
        assertTrue(NavGlide.shouldReanchorAfterStartup(firstReliableFix = true, distance = 1_100.0, accuracy = 8.0))
        assertFalse(NavGlide.shouldReanchorAfterStartup(firstReliableFix = false, distance = 1_100.0, accuracy = 8.0))
        assertFalse(NavGlide.shouldReanchorAfterStartup(firstReliableFix = true, distance = 16.0, accuracy = 15.0))
    }

    @Test fun vehicleCanTurnRelativeToTheFollowingCameraAcrossNorth() {
        assertEquals(28.0, NavGlide.shortestTurn(350.0, 18.0))
        assertEquals(-28.0, NavGlide.shortestTurn(18.0, 350.0))
        assertEquals(0.0, NavGlide.shortestTurn(90.0, 90.0))
    }
    @Test fun theFirstCameraAndArrowShareTheUnpaddedAnchor() {
        assertEquals(400f, NavGlide.carY(800f, insetsBlend = 0f))
        val halfway = NavGlide.carY(800f, insetsBlend = 0.5f)
        assertTrue(halfway in 400f..NavGlide.carY(800f))
        assertTrue(NavGlide.matchesArrowPosition(200.0, 400.0, 400, 800, DoubleArray(4), 1.0))
    }

    @Test fun recoveryCentersTheOverlayAndNativeCameraAtTheSamePoint() {
        for (height in listOf(160f, 520f, 800f)) {
            val center = height / 2
            assertEquals(center, NavGlide.carY(height, north = 0.3f, centered = true))
            assertEquals(center, NavGlide.carY(height, compact = true, centered = true))
            assertTrue(NavGlide.matchesArrowPosition(200.0, center.toDouble(), 400, height.toInt(), DoubleArray(4), 1.0))
        }
    }

    @Test fun routeTrimComputesAccurateMercatorProgressAndClampsBounds() {
        val line = listOf(
            LatLng(50.000, 14.400),
            LatLng(50.010, 14.400),
            LatLng(50.020, 14.400),
        )
        val geo = app.kite.core.Geo.cumulative(line)
        val merc = RouteTrim.mercatorCumulative(line)
        assertEquals(0.0, RouteTrim.trimFraction(0.0, 0.0, geo, merc))
        assertEquals(0.0, RouteTrim.trimFraction(50.0, 100.0, geo, merc))
        val mid = RouteTrim.trimFraction(geo.last() / 2.0, 0.0, geo, merc)
        assertTrue(mid in 0.49..0.51, "Expected ~0.5 midpoint trim, got $mid")
        val atEnd = RouteTrim.trimFraction(geo.last() + 500.0, 0.0, geo, merc)
        assertEquals(0.9995, atEnd, absoluteTolerance = 1e-6)
        assertEquals(0.0, RouteTrim.trimFraction(100.0, 0.0, DoubleArray(0), DoubleArray(0)))
        assertEquals(0.0, RouteTrim.trimFraction(100.0, 0.0, doubleArrayOf(0.0), doubleArrayOf(0.0)))
    }

    @Test fun navigationBearingTrustsRoadTangentOnRouteAndFiltersNoisyGpsOffRoute() {
        // On route: always follow snapped road tangent, ignoring jittery GPS course
        assertEquals(
            84.0,
            NavGlide.resolveNavigationBearing(
                onRoute = true, roadHeading = 84.0, gpsCourse = 127.0, speedMps = 15.0, accuracyMeters = 5.0, currentBearing = 82.0,
            ),
        )
        // Off route with reliable speed & accuracy: accept GPS course
        assertEquals(
            127.0,
            NavGlide.resolveNavigationBearing(
                onRoute = false, roadHeading = 84.0, gpsCourse = 127.0, speedMps = 6.0, accuracyMeters = 12.0, currentBearing = 82.0,
            ),
        )
        // Off route while stopped or inaccurate: hold current bearing to prevent spinning
        assertEquals(
            82.0,
            NavGlide.resolveNavigationBearing(
                onRoute = false, roadHeading = 84.0, gpsCourse = 210.0, speedMps = 0.8, accuracyMeters = 10.0, currentBearing = 82.0,
            ),
        )
        assertEquals(
            82.0,
            NavGlide.resolveNavigationBearing(
                onRoute = false, roadHeading = 84.0, gpsCourse = 210.0, speedMps = 8.0, accuracyMeters = 45.0, currentBearing = 82.0,
            ),
        )
    }

    @Test fun stabilizedCarTurnRemovesMicroDriftHeadingUpAndPreservesNorthUpAngles() {
        assertEquals(0f, NavGlide.stabilizedCarTurn(90.0, 90.9, northBlend = 0.0, compassActive = false, onRoute = true))
        assertEquals(14f, NavGlide.stabilizedCarTurn(90.0, 104.0, northBlend = 0.0, compassActive = false, onRoute = true))
        assertEquals(0.9f, NavGlide.stabilizedCarTurn(90.0, 90.9, northBlend = 1.0, compassActive = false, onRoute = true), 0.01f)
        assertEquals(135f, NavGlide.stabilizedCarTurn(0.0, 135.0, northBlend = 1.0, compassActive = false, onRoute = true))
        assertEquals(-90f, NavGlide.stabilizedCarTurn(0.0, 270.0, northBlend = 0.0, compassActive = true, onRoute = true))
    }
}
