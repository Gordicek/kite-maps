package app.kite

import app.kite.ui.SettingsScreen
import app.kite.ui.popSettingsScreen
import app.kite.ui.pushSettingsScreen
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

    @Test fun settingsTrailHandlesOfflineBackAndPreventsCycles() {
        val (s1, t1) = pushSettingsScreen(SettingsScreen.MENU, emptyList(), SettingsScreen.OFFLINE)
        assertEquals(SettingsScreen.OFFLINE, s1)
        assertEquals(listOf(SettingsScreen.MENU.name), t1)

        val (back1, bt1) = popSettingsScreen(s1, t1)
        assertEquals(SettingsScreen.MENU, back1)
        assertTrue(bt1.isEmpty())

        // Stale trail from MENU must be cleared when opening another section
        val (s2, t2) = pushSettingsScreen(SettingsScreen.MENU, listOf(SettingsScreen.OFFLINE.name), SettingsScreen.MAP)
        assertEquals(SettingsScreen.MAP, s2)
        assertEquals(listOf(SettingsScreen.MENU.name), t2)

        // Nested navigation unwinds cleanly and avoids cycles
        val (s3, t3) = pushSettingsScreen(SettingsScreen.OFFLINE, listOf(SettingsScreen.MENU.name), SettingsScreen.MAP)
        assertEquals(SettingsScreen.MAP, s3)
        assertEquals(listOf(SettingsScreen.MENU.name, SettingsScreen.OFFLINE.name), t3)

        val (cycled, ct) = pushSettingsScreen(s3, t3, SettingsScreen.OFFLINE)
        assertEquals(SettingsScreen.OFFLINE, cycled)
        assertEquals(listOf(SettingsScreen.MENU.name), ct)

        val (menuStay, menuTrail) = popSettingsScreen(SettingsScreen.MENU, emptyList())
        assertEquals(SettingsScreen.MENU, menuStay)
        assertTrue(menuTrail.isEmpty())
    }

    @Test fun release0919DesignOptionsAreAvailable() {
        assertEquals(6, DriveMarker.entries.size)
        assertTrue(DriveMarker.MATERIAL3 in DriveMarker.entries)
        assertTrue(DriveMarker.SPORT_GT in DriveMarker.entries)
        assertTrue(DriveMarker.SUV_EV in DriveMarker.entries)
        assertEquals(6, RoadStripStyle.entries.size)
        assertTrue(PlaceCardStyle.HORIZON in PlaceCardStyle.entries)
        assertTrue(PlaceCardStyle.EDITORIAL in PlaceCardStyle.entries)
    }
}
