package app.kite

import app.kite.ui.SettingsScreen
import app.kite.ui.popSettingsScreen
import app.kite.ui.pushSettingsScreen
import app.kite.ui.searchSettings
import app.kite.ui.settingsTargetMatches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun libreTonePreservesUserBlackAndRoute() {
        val night = MapPalette.default(true)
        assertTrue(night.libreColor(MapColor.BUILDINGS, true) != night[MapColor.BUILDINGS])
        assertEquals(night[MapColor.ROUTE], night.libreColor(MapColor.ROUTE, true))
        assertEquals("#000000", night.change(MapColor.LAND, "#000000").libreColor(MapColor.LAND, true))
    }

    @Test fun release0919DesignOptionsAreAvailable() {
        assertEquals(5, DriveMarker.entries.size)
        assertTrue(DriveMarker.MATERIAL3 in DriveMarker.entries)
        assertTrue(DriveMarker.SPORT_GT in DriveMarker.entries)
        assertTrue(DriveMarker.SUV_EV in DriveMarker.entries)
        assertEquals(7, RoadStripStyle.entries.size)
        assertTrue(RoadStripStyle.VELA in RoadStripStyle.entries)
        assertTrue(PlaceCardStyle.HORIZON in PlaceCardStyle.entries)
        assertTrue(PlaceCardStyle.EDITORIAL in PlaceCardStyle.entries)
        assertEquals(8, DirectionsCardStyle.entries.size)
        assertTrue(DirectionsCardStyle.MATERIAL3 in DirectionsCardStyle.entries)
        for (name in listOf("INK", "AIR")) {
            assertEquals(name, PlaceCardStyle.valueOf(name).name)
            assertEquals(name, PlaceActionBarStyle.valueOf(name).name)
            assertEquals(name, GuidanceCardStyle.valueOf(name).name)
            assertEquals(name, DirectionsCardStyle.valueOf(name).name)
        }
        assertTrue(DirectionsCardStyle.CLEAN_VELA in DirectionsCardStyle.entries)
        assertTrue(DirectionsCardStyle.IMMERSIVE_GLASS in DirectionsCardStyle.entries)
    }

    @Test fun preRouteStudioAndNavigationReorgAreDiscoverable() {
        assertTrue(searchSettings("vela clean").any { it.screen == SettingsScreen.PRE_ROUTE_STUDIO })
        assertTrue(searchSettings("studio karty").any { it.screen == SettingsScreen.PRE_ROUTE_STUDIO })
        assertTrue(searchSettings("počasí na trase").any { it.screen == SettingsScreen.PRE_ROUTE_STUDIO })
        assertTrue(searchSettings("lookahead").any { it.screen == SettingsScreen.ROAD_AHEAD && it.target == "Lookahead distance" })
        assertTrue(searchSettings("benzínky").any { it.screen == SettingsScreen.NAVIGATION && it.target == "Fuel stations on my side only" })
        assertTrue(searchSettings("štítků").any { it.screen == SettingsScreen.NAVIGATION && it.target == "Stop badge style on map" })
        assertTrue(searchSettings("Default navigation view").any { it.screen == SettingsScreen.NAVIGATION })
        assertTrue(searchSettings("Navigation start animation").any { it.screen == SettingsScreen.NAVIGATION })
    }

    @Test fun settingsTargetMatchesBothEnglishAndCzechKtRows() {
        assertTrue(settingsTargetMatches("Default navigation view", "Default navigation view"))
        assertTrue(settingsTargetMatches("Výchozí pohled při navigaci", "Default navigation view"))
        assertTrue(settingsTargetMatches("Animace při spuštění navigace", "Navigation start animation"))
        assertTrue(settingsTargetMatches("Benzínky jen na mojí straně cesty", "Fuel stations on my side only"))
        assertTrue(settingsTargetMatches("Počasí na trase", "Weather along the route"))
        assertFalse(settingsTargetMatches("Night mode in tunnels", "Default navigation view"))
    }

    @Test fun roadAheadAutoLookaheadDefaultsAndFetchDistanceWork() {
        assertEquals(3, AppSettings.effectiveDrivingAheadCityKm(0))
        assertEquals(15, AppSettings.effectiveDrivingAheadHighwayKm(0))
        assertEquals(15_000.0, AppSettings.effectiveDrivingAheadFetchMeters(0, 0), 0.1)
        assertEquals(6, AppSettings.effectiveDrivingAheadCityKm(6))
        assertEquals(30, AppSettings.effectiveDrivingAheadHighwayKm(30))
        assertEquals(30_000.0, AppSettings.effectiveDrivingAheadFetchMeters(6, 30), 0.1)
    }

    @Test fun m3PaletteVariantsAndFontsSubpageAreWired() {
        assertEquals(5, M3PaletteVariant.entries.size)
        assertTrue(searchSettings("surface shading").any { it.screen == SettingsScreen.APPEARANCE })
        assertTrue(searchSettings("ui scale").any { it.screen == SettingsScreen.APPEARANCE })
        assertTrue(searchSettings("font").any { it.screen == SettingsScreen.FONTS })
        assertTrue(searchSettings("station photos").any { it.screen == SettingsScreen.TRANSIT })
    }

    @Test fun interfacePalettesSupportClassicGlossyAndExpressive() {
        assertEquals(1, InterfacePalette.entries.size)
        assertEquals(InterfacePalette.EXPRESSIVE, InterfacePalette.fromPreference("KITE"))
        assertEquals(InterfacePalette.EXPRESSIVE, InterfacePalette.fromPreference("GLOSSY"))
        assertEquals(InterfacePalette.EXPRESSIVE, InterfacePalette.fromPreference("EXPRESSIVE"))
        assertEquals(InterfacePalette.EXPRESSIVE, InterfacePalette.fromPreference("WALLPAPER"))
        assertEquals(InterfacePalette.EXPRESSIVE, InterfacePalette.fromPreference(null))
    }

    @Test fun mapControlIconStylesPlanningToggleAndCorridorAnchorsWork() {
        assertEquals(6, MapControlIconStyle.entries.size)
        assertTrue(MapControlIconStyle.entries.containsAll(listOf(MapControlIconStyle.INK, MapControlIconStyle.AIR)))
        assertTrue(searchSettings("plánování").any { it.screen == SettingsScreen.APPEARANCE && it.target == "Show Planning tab" })
        assertTrue(searchSettings("barvy ikon na mapě").any { it.screen == SettingsScreen.APPEARANCE && it.target == "Map button icon colors" })
        val anchorsMid = OutingPlanner.corridorAnchors(app.kite.core.LatLng(49.59, 17.25), app.kite.core.LatLng(50.08, 14.42), midpointOnly = true)
        assertEquals(1, anchorsMid.size)
        assertEquals(49.835, anchorsMid.first().lat, 0.01)
        val anchorsLong = OutingPlanner.corridorAnchors(app.kite.core.LatLng(49.59, 17.25), app.kite.core.LatLng(50.08, 14.42), midpointOnly = false)
        assertEquals(3, anchorsLong.size)
    }
}
