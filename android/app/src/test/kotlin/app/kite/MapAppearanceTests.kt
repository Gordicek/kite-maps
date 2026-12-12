package app.kite

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.kite.ui.guidanceInk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapAppearanceTests {
    @Test fun coldStartRestoresOnlyValidStoredMapCoordinates() {
        assertEquals(app.kite.core.LatLng(49.593, 17.25), decodeMapPosition("49.593,17.25"))
        assertEquals(null, decodeMapPosition("NaN,17.25"))
        assertEquals(null, decodeMapPosition("49.593,-181"))
        assertEquals(null, decodeMapPosition("49.593"))
    }

    @Test fun blackDarkPanelKeepsNestedSurfacesVisible() {
        val tones = panelTones(Color.Black, dark = true, amoled = false)
        assertEquals(Color.Black, tones.sheet)
        assertEquals(Color.Black, tones.ground)
        assertEquals(Color(0xFF171717), tones.surface)
        assertEquals(Color(0xFF262626), tones.chip)
    }

    @Test fun amoledKeepsBlackSurfacesAndReadableNestedControls() {
        val tones = panelTones(Color(0xFF643A23), dark = true, amoled = true)
        assertEquals(Color.Black, tones.sheet)
        assertEquals(Color.Black, tones.ground)
        assertEquals(Color.Black, tones.surface)
        assertTrue(tones.chip.red > 0.1f)
        val blackPanelAmoled = panelTones(Color.Black, dark = true, amoled = true)
        assertEquals(Color.Black, blackPanelAmoled.surface)
    }

    @Test fun guidanceInkKeepsNeutralContrastOnWarmCustomSurfaces() {
        for (surface in listOf(Color.Black, Color.White, Color(0xFF724F34), Color(0xFFFFDCC0), Color(0xFF757575))) {
            val bg = surface.luminance()
            val fg = guidanceInk(surface).luminance()
            assertTrue((maxOf(bg, fg) + 0.05f) / (minOf(bg, fg) + 0.05f) >= 4.5f)
        }
    }

    @Test fun sideStreetLabelsKeepContrastInEveryPalette() {
        fun luminance(hex: String) = Color(hex.drop(1).toLong(16) or 0xFF000000).luminance()
        for (dark in listOf(false, true)) {
            val palettes = MapPalette.presets(dark).values + MapPalette.default(dark)
                .change(MapColor.ROUTE, if (dark) "#000000" else "#FFFFFF")
                .change(MapColor.STREETS, if (dark) "#FFFFFF" else "#000000")
            for (palette in palettes) {
                val (ink, halo) = palette.sideStreetLabel(dark)
                val fg = luminance(ink)
                val bg = luminance(halo)
                assertTrue((maxOf(bg, fg) + 0.05f) / (minOf(bg, fg) + 0.05f) >= 4.5f)
            }
        }
    }

    @Test fun customNightAndClassicHaveDistinctMapboxPaint() {
        val classic = MapPalette.default(true)
        val custom = MapPalette.night.getValue("Moonlit")
        val defaultStyle = StandardBasemap.config(true, classic, buildings = true, trees = true, indoor = false)
        val customStyle = StandardBasemap.config(true, custom, buildings = true, trees = true, indoor = false)
        assertEquals("night", defaultStyle["lightPreset"])
        assertEquals(false, defaultStyle["showHdRoads"])
        assertEquals(false, customStyle["showHdRoads"])
        assertEquals(classic[MapColor.LAND], defaultStyle["colorLand"])
        assertEquals(custom.mapboxColor(MapColor.STREETS, true), customStyle["colorHdRoads"])
        assertTrue(customStyle["colorBuildings"] != defaultStyle["colorBuildings"])
    }

    @Test fun lightToDarkSwitchReloadsStyleAndTunnelUsesRuntimeNightLights() {
        val dayLook = MapboxScenery.Look(
            dark = false, satellite = false, terrain = false, shade = false,
            shadows = true, lamps = true, traffic = false, palette = MapPalette.default(false),
        )
        val afterglowNight = dayLook.copy(dark = true, palette = MapPalette.night.getValue("Afterglow"))
        val horizonNight = dayLook.copy(dark = true, palette = MapPalette.default(true))
        val tunnelNight = dayLook.copy(dark = true, tunnel = true, palette = MapPalette.tunnelNight)

        assertTrue(MapboxScenery.shouldReloadStyle(dayLook, afterglowNight))
        assertTrue(MapboxScenery.shouldReloadStyle(dayLook, horizonNight))
        assertTrue(MapboxScenery.shouldReloadStyle(afterglowNight, dayLook))
        assertEquals(false, MapboxScenery.shouldReloadStyle(dayLook, tunnelNight))

        // Runtime dark transition (such as tunnel entry with shadows=true) must still replace daytime sun lights
        assertTrue(StandardBasemap.runtimeLights(dark = true, horizon = false, shadows = true) != null)
        assertEquals(true, StandardBasemap.config(false, MapPalette.default(false), true, true, false)["showHdRoads"])
        assertEquals(false, StandardBasemap.config(true, MapPalette.night.getValue("Afterglow"), true, true, false)["showHdRoads"])
    }

    @Test fun horizonReadableColorLiftsDarkMarkerColorsWithoutWashingToWhite() {
        for (darkTint in listOf(Color(0xFF29558C), Color(0xFF835021), Color(0xFF126782))) {
            val lifted = app.kite.ui.horizonReadableColor(darkTint)
            assertTrue("Expected lifted color to be readable on dark capsule", lifted.luminance() >= 0.35f)
            assertTrue("Expected lifted color to preserve hue instead of pure white", lifted != Color.White)
        }
        val bright = Color(0xFFA8CBFF)
        assertEquals(bright, app.kite.ui.horizonReadableColor(bright))
    }

    @Test fun zoomedInPoiExpressionsUseVelaProminenceCurveAndUncappedOsmSuppression() {
        val iconSize = KiteMap.ambientIconSize(1.0)
        assertTrue(
            "Expected Vela prominence interpolate icon-size expression, got $iconSize",
            iconSize.startsWith("""["interpolate",["linear"],["coalesce",["get","prominence"],0],0.0,0.78,8.0,1.3]"""),
        )

        val manyNames = (1..120).map { "place-name-$it" }.toSet()
        val filter = OpenMapStyle.filter(setOf(OpenPlaceGroup.FOOD, OpenPlaceGroup.SHOP), manyNames)
        val count = Regex("place-name-\\d+").findAll(filter).map { it.value }.toSet().size
        assertEquals("Expected all viewport-decluttered OSM twins preserved without .take(40) cap", 120, count)

        val no3d = StandardBasemap.config(true, MapPalette.default(true), buildings = false, trees = false, indoor = false)
        assertEquals(false, no3d["show3dObjects"])
    }

    @Test fun iconPacksFontsAndControlsLayoutMatchRelease100Spec() {
        assertEquals(listOf(MarkerTheme.MINIMAL, MarkerTheme.VELA, MarkerTheme.M3_TONAL, MarkerTheme.MODERN), MarkerTheme.selectable)
        assertEquals(false, MarkerTheme.CLASSIC in MarkerTheme.selectable)

        for (font in AppFont.entries) {
            assertTrue("Font ${font.name} must resolve cleanly", fontFamilyFor(font) != null)
        }

        val initial = MapControlsLayout.defaultBrowse()
        val first = initial.items.first()
        val moved = initial.withMoved(first.id, 0.37f, 0.62f, snapEdges = true)
        val updated = moved.get(first.id)!!
        assertEquals(0.37f, updated.x, 0.0001f)
        assertEquals(0.62f, updated.y, 0.0001f)
    }
}
