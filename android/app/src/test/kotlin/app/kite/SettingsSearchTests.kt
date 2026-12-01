package app.kite

import app.kite.ui.SettingsScreen
import app.kite.ui.searchSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTests {
    @Test fun bothParkingControlsLeadToDrivingInEitherLanguage() {
        for (query in listOf("Parkování", "PARKOVANI", "parking")) {
            val matches = searchSettings(query).filter { it.screen == SettingsScreen.NAVIGATION }
            assertEquals(setOf("Parking near destination", "Parking button on the map"), matches.map { it.target }.toSet())
        }
    }

    @Test fun technicalAndEverydayTermsOpenTheirOwnSections() {
        assertEquals("Show FPS", searchSettings("fps").first().target)
        assertEquals("Mapbox public token", searchSettings("mapbox, TOKEN").first().target)
        assertTrue(searchSettings("tmavý").any { it.target == "Map lighting" })
        assertTrue(searchSettings("radary").any { it.screen == SettingsScreen.CAMERAS && it.target == "Show speed cameras during guidance" })
        assertTrue(searchSettings("xyzzy").isEmpty())
    }

    @Test fun refactoredScreensAreDiscoverableInSearch() {
        assertTrue(searchSettings("editor karty").any { it.screen == SettingsScreen.PLACE_CARD_STUDIO })
        assertTrue(searchSettings("záloha").any { it.screen == SettingsScreen.BACKUP })
        assertTrue(searchSettings("odkazy").any { it.screen == SettingsScreen.INTEGRATIONS })
        assertTrue(searchSettings("animace").any { it.screen == SettingsScreen.APPEARANCE })
    }
}
