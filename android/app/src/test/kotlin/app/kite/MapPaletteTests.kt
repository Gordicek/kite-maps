package app.kite

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

class MapPaletteTests {
    @Test fun previousNightPaletteSurvivesUpgrade() {
        val saved = "#11141B,#183041,#243832,#242C39,#454F60,#6F7787,#60D6CC"
        val restored = requireNotNull(MapPalette.decode(saved))
        assertFalse(restored.horizon)
        assertEquals(saved, restored.encode())
    }

    @Test fun expressiveMapUsesTheSystemAccentInLightAndDarkArt() {
        val light = lightColorScheme(primary = Color(0xFFAA4300), primaryContainer = Color(0xFFFFDBC8)).mapArtwork(false)
        val dark = darkColorScheme(primary = Color(0xFFFFB68C), primaryContainer = Color(0xFF74320C)).mapArtwork(true)
        assertFalse(light.horizon)
        assertFalse(dark.horizon)
        assertEquals("#AA4300", light[MapColor.ROUTE])
        assertEquals("#FFB68C", dark[MapColor.ROUTE])
        assertNotEquals(light[MapColor.HIGHWAYS], dark[MapColor.HIGHWAYS])
        assertEquals(dark, MapPalette.decode(dark.encode()))
        assertEquals(light, MapPalette.presets(false, light)[MapPalette.EXPRESSIVE_LABEL])
        assertTrue(MapPalette.default(dark = true).horizon)
    }

    @Test fun bothOldExpressivePreferencesMigrateToDynamicColor() {
        assertEquals(InterfacePalette.EXPRESSIVE, InterfacePalette.fromPreference("WALLPAPER"))
        assertEquals(InterfacePalette.EXPRESSIVE, InterfacePalette.fromPreference("EXPRESSIVE"))
        assertEquals(InterfacePalette.EXPRESSIVE, InterfacePalette.fromPreference("KITE"))
        val obsolete = MapPalette.decode("#FAF2F9,#ABD2EA,#C5DCCB,#DED2E5,#FFFBFF,#E6BAF8,#6D3AB4")
        assertTrue(requireNotNull(obsolete).wasFixedExpressive())
    }

    @Test fun editedHorizonPaletteKeepsItsBaseTheme() {
        val night = MapPalette.default(dark = true)
        val edited = night.change(MapColor.ROUTE, "#AABBCC")
        assertTrue(edited.horizon)
        assertEquals("#9FABBD", edited[MapColor.LAND])
        assertEquals("#EEF4FF", edited[MapColor.BUILDINGS])
        assertEquals(edited, MapPalette.decode(edited.encode()))
    }

    @Test fun customDarkThemesAndExpressiveUseCalibratedMapboxNightAlbedos() {
        val classic = MapPalette.default(dark = true)
        assertEquals("#9FABBD", classic.mapboxColor(MapColor.LAND, dark = true))
        assertEquals("#EEF4FF", classic.mapboxColor(MapColor.BUILDINGS, dark = true))

        val roseDark = darkColorScheme(
            primary = Color(0xFFFFB1C8),
            secondary = Color(0xFF9ECAE6),
            tertiary = Color(0xFF7FD19C),
        ).mapArtwork(true)
        val forestDark = darkColorScheme(
            primary = Color(0xFF86EFAC),
            secondary = Color(0xFF7CC4E8),
            tertiary = Color(0xFF5EEAD4),
        ).mapArtwork(true)

        val targets = listOf(
            MapColor.LAND to (0.58..0.78),
            MapColor.PARKS to (0.50..0.70),
            MapColor.BUILDINGS to (0.84..0.96),
            MapColor.STREETS to (0.73..0.89),
            MapColor.HIGHWAYS to (0.77..0.93),
        )
        val candidatePalettes = MapPalette.night.filterKeys { it != "Kite Standard" } +
            mapOf("Expressive Rose" to roseDark, "Expressive Forest" to forestDark)

        for ((name, palette) in candidatePalettes) {
            assertFalse(palette.horizon)
            for ((field, range) in targets) {
                val stored = hexHslLightness(palette[field])
                val albedo = hexHslLightness(palette.mapboxColor(field, dark = true))
                val storedLimit = if (field == MapColor.HIGHWAYS) 0.65 else 0.52
                assertTrue(stored < storedLimit, "Expected stored $name/$field lightness ($stored) to stay dark")
                assertTrue(albedo in range, "Expected calibrated $name/$field Mapbox albedo ($albedo) in $range")
            }
            assertEquals(palette[MapColor.ROUTE], palette.mapboxColor(MapColor.ROUTE, dark = true))
        }
    }

    @Test fun previous0916NightPresetsUpgradeCleanly() {
        val prevMoonlit = requireNotNull(MapPalette.decode("#1C2638,#123456,#1F443A,#2C3A52,#374A68,#55719C,#7DD3FC"))
        assertEquals(MapPalette.night.getValue("Moonlit"), prevMoonlit.updatedPreset())
        val prevTwilight = requireNotNull(MapPalette.decode("#232133,#183350,#23443A,#35324C,#444061,#655E8C,#C4B5FD"))
        assertEquals(MapPalette.night.getValue("Twilight"), prevTwilight.updatedPreset())
    }
}
