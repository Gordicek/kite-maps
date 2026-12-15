package app.kite

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One set of rules for the interface colours: shading, a chosen panel, and what Monochrome does with an accent. */
class ColorUnificationTests {
    private val emerald = Color(0xFF22C55E)
    private val lilac = Color(0xFF6750A4)

    @Test fun surfaceShadingIsFeltInDarkModeTooAndStaysWithinItsCaps() {
        for (variant in listOf(M3PaletteVariant.EXPRESSIVE, M3PaletteVariant.TONAL_SPOT, M3PaletteVariant.VIBRANT)) {
            val light = surfaceShading(24, variant, dark = false, weight = 0.31f)
            val dark = surfaceShading(24, variant, dark = true, weight = 0.31f)
            assertTrue(dark > light, "$variant: a dark surface takes more of the tint to show it ($dark vs $light)")
            assertEquals(light * 1.5f, dark, 0.0001f, "$variant: half again as much, as before it was too faint to see")
        }
        // The default look of a card in the dark: what it was, times a half.
        assertEquals(0.24f * 1.10f * 0.31f * 1.5f, surfaceShading(24, M3PaletteVariant.EXPRESSIVE, dark = true, weight = 0.31f), 0.0001f)
        // Off is off, and no surface takes more than its cap, however far the slider goes.
        assertEquals(0f, surfaceShading(0, M3PaletteVariant.EXPRESSIVE, dark = true, weight = 0.34f))
        assertEquals(0.34f, surfaceShading(100, M3PaletteVariant.VIBRANT, dark = true, weight = 0.34f), 0.0001f, "the dark cap is not lower than it was")
        assertEquals(0.24f, surfaceShading(100, M3PaletteVariant.VIBRANT, dark = false, weight = 0.34f), 0.0001f)
        // Monochrome has no accent to shade with.
        assertEquals(0f, surfaceShading(100, M3PaletteVariant.MONOCHROME, dark = true, weight = 0.34f))
        // A slider beyond its range is read as its end, never as a negative.
        assertEquals(0f, surfaceShading(-5, M3PaletteVariant.EXPRESSIVE, dark = false, weight = 0.31f))
        assertTrue(surfaceShading(400, M3PaletteVariant.EXPRESSIVE, dark = false, weight = 0.31f) <= 0.24f)
    }

    @Test fun theTintGrowsEvenlyWithTheSliderInBothModes() {
        // The default scheme itself is built with android.graphics (see the note in the checklist:
        // it cannot run on the JVM); what feeds it is this rule, for every surface level.
        for (dark in listOf(false, true)) {
            for (weight in listOf(0.16f, 0.22f, 0.25f, 0.28f, 0.31f, 0.34f)) {
                val half = surfaceShading(50, M3PaletteVariant.EXPRESSIVE, dark, weight)
                val full = surfaceShading(100, M3PaletteVariant.EXPRESSIVE, dark, weight)
                assertTrue(half > 0f && half < full, "dark=$dark weight=$weight: halfway is between off and full ($half, $full)")
                assertEquals(minOf(2f * half, full), full, 0.0001f, "dark=$dark weight=$weight: even, up to the cap")
            }
        }
    }

    @Test fun aChosenPanelColourTakesTheSameShadingAsTheDefaultScheme() {
        val base = Color(0xFF1B1F26)
        val plain = panelTones(base, dark = true)
        val weights = mutableListOf<Float>()
        val shaded = panelTones(base, dark = true, tint = lilac) { weight ->
            weights += weight
            surfaceShading(100, M3PaletteVariant.EXPRESSIVE, dark = true, weight)
        }
        // The sheet is the colour that was chosen, as it was; the levels above it take the accent.
        assertEquals(base, shaded.sheet)
        assertEquals(plain.sheet, shaded.sheet)
        assertTrue(shaded.ground != plain.ground && shaded.surface != plain.surface && shaded.chip != plain.chip)
        // The levels are shaded by the default scheme's own weights, in its order.
        assertEquals(listOf(0.22f, 0.31f, 0.34f), weights)
        // Each level keeps its lift and moves towards the accent: never away from the ink it was lifted to.
        assertTrue(shaded.surface.luminance() > base.luminance(), "a card on a dark panel is still lighter than the panel")
        // Without shading asked for, the panel is what it was before the setting existed.
        assertEquals(plain.surface, panelTones(base, dark = true, tint = lilac).surface)
    }

    @Test fun blackStaysBlackWhateverTheShading() {
        val black = panelTones(Color.Black, dark = true, tint = emerald) { 0.34f }
        assertEquals(Color.Black, black.sheet)
        assertEquals(Color.Black, black.ground)
        val amoled = panelTones(Color(0xFF643A23), dark = true, amoled = true, tint = emerald) { 0.34f }
        assertEquals(Color.Black, amoled.sheet)
        assertEquals(Color.Black, amoled.surface)
    }

    @Test fun monochromeDropsThePickedAccentWithoutARestart() {
        val green = pickedAccent("#22C55E", M3PaletteVariant.EXPRESSIVE)
        assertEquals(Color(0xFF22C55E), green)
        assertEquals(green, pickedAccent("#22C55E", M3PaletteVariant.TONAL_SPOT))
        assertNull(pickedAccent("#22C55E", M3PaletteVariant.MONOCHROME), "under Monochrome no icon, pill or control keeps the old colour")
        assertNull(pickedAccent(null, M3PaletteVariant.EXPRESSIVE), "the wallpaper's own colours")
        assertNull(pickedAccent("not a colour", M3PaletteVariant.EXPRESSIVE))
    }

    @Test fun anAccentIgnoredByMonochromeLeavesNothingForTheChromeToTint() {
        val mono = MapChrome(pickedAccent("#22C55E", M3PaletteVariant.MONOCHROME), null)
        assertNull(mono.accent)
        val expressive = MapChrome(pickedAccent("#22C55E", M3PaletteVariant.EXPRESSIVE), null)
        assertEquals(Color(0xFF22C55E), expressive.accent)
    }
}
