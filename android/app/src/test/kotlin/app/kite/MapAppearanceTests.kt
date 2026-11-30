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
        val tones = panelTones(Color.Black, dark = true)
        assertEquals(Color.Black, tones.sheet)
        assertEquals(Color.Black, tones.ground)
        assertTrue(tones.surface.red > tones.ground.red)
        assertTrue(tones.chip.red > tones.surface.red)
    }

    @Test fun amoledKeepsBlackSurfacesAndReadableNestedControls() {
        val tones = panelTones(Color(0xFF643A23), dark = true, amoled = true)
        assertEquals(Color.Black, tones.sheet)
        assertEquals(Color.Black, tones.ground)
        assertEquals(Color.Black, tones.surface)
        assertTrue(tones.chip.red > 0.1f)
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
        assertEquals(classic[MapColor.LAND], defaultStyle["colorLand"])
        assertEquals(custom.mapboxColor(MapColor.STREETS, true), customStyle["colorHdRoads"])
        assertTrue(customStyle["colorBuildings"] != defaultStyle["colorBuildings"])
    }
}
