package app.kite

import app.kite.core.LatLng
import app.kite.core.Place
import app.kite.ui.SettingsScreen
import app.kite.ui.searchSettings
import kotlin.test.*
import org.junit.Test

class MapPolishTests {
    @Test fun ambientFilteringIsCategoryBasedAndAccentInsensitive() {
        val p = Place("test", "U koše", LatLng(49.0, 17.0), "google")
        for (c in listOf("Odpadkový koš", "waste_basket", "farmLand", "Pole", "Parkovací místo")) {
            assertFalse(OpenMapStyle.ambientDestination(p.copy(category = c)), c)
        }
        assertTrue(OpenMapStyle.ambientDestination(p.copy(name = "Pole", category = "Restaurant")))
    }

    @Test fun smartFilterRemainsValidWithQuotedNamesAndCzechLabels() {
        for (density in MapPoiDensity.entries) {
            val filter = OpenMapStyle.filter(OpenPlaceGroup.entries.toSet(), setOf("U \"Lípy\"", "Čajovna"),
                browsing = true, density = density)
            assertTrue(app.kite.core.Json.parse(filter) is List<*>)
            assertTrue(filter.contains("waste_basket"))
            assertTrue(filter.contains("farmland"))
        }
        assertFalse(OpenMapStyle.filter(setOf(OpenPlaceGroup.MORE), browsing = false).contains("waste_basket"))
    }

    @Test fun blackStaysBlackAfterPaletteRoundTrip() {
        for (dark in listOf(true, false)) {
            val p = MapPalette.default(dark).change(MapColor.LAND, "#000000")
            val restored = requireNotNull(MapPalette.decode(p.encode()))
            assertEquals("#000000", restored.previewColor(MapColor.LAND, dark))
            assertEquals("#000000", restored.mapboxColor(MapColor.LAND, dark))
        }
    }

    @Test fun simpleSettingsDoNotLeadToHiddenDiagnostics() {
        assertTrue(searchSettings("diagnostika").any { it.screen == SettingsScreen.DIAGNOSTICS })
        assertFalse(searchSettings("diagnostika", simple = true).any { it.screen == SettingsScreen.DIAGNOSTICS })
        assertTrue(searchSettings("vzhled", simple = true).isNotEmpty())
    }
}
