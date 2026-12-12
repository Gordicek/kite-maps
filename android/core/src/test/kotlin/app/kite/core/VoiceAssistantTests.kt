package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VoiceAssistantTests {
    @Test fun detectsCzechAndEnglishIncludingExplicitLanguageSwitches() {
        assertEquals("cs-CZ", MapAssistant.detectVoiceLanguage("Ukaž mi Karlštejn", "en-US"))
        assertEquals("cs-CZ", MapAssistant.detectVoiceLanguage("Ano, naviguj me pomoci nejrychlejsi trasy", "en-US"))
        assertEquals("cs-CZ", MapAssistant.detectVoiceLanguage("Mluv česky prosím", "en-US"))
        assertEquals("cs-CZ", MapAssistant.detectVoiceLanguage("Switch to Czech", "en-US"))
        assertEquals("en-US", MapAssistant.detectVoiceLanguage("Yes navigate me using fastest route", "cs-CZ"))
        assertEquals("en-US", MapAssistant.detectVoiceLanguage("Speak English please", "cs-CZ"))
        // English commands with Czech proper nouns (diacritics) must stay English!
        assertEquals("en-US", MapAssistant.detectVoiceLanguage("Navigate to Český Krumlov", "en-US"))
        assertEquals("en-US", MapAssistant.detectVoiceLanguage("Show me Staré Město", "en-US"))
        assertEquals("en-US", MapAssistant.detectVoiceLanguage("Take me to Václavské náměstí", "en-US"))
        // Pure Czech sentence with diacritics and no English words switches to Czech
        assertEquals("cs-CZ", MapAssistant.detectVoiceLanguage("Přímá cesta na letiště", "en-US"))
        assertEquals("en-US", MapAssistant.detectVoiceLanguage("", "en-US"))
        assertEquals("cs-CZ", MapAssistant.detectVoiceLanguage("12345", "cs-CZ"))
    }

    @Test fun parsesRichAutonomousVoiceReplyFields() {
        val reply = MapAssistant.parseVoiceReply(
            mapOf(
                "spoken" to "Spouštím nejrychlejší trasu přes Google Mapy.",
                "language" to "cs",
                "action" to "START_NAVIGATION",
                "query" to "Karlštejn",
                "travelMode" to "DRIVE",
                "routeEngine" to "Google",
                "routePreference" to "fastest",
                "onHighwayOnly" to true,
                "sameSideOnly" to true,
                "keepListening" to false,
            ),
            fallbackLanguage = "en-US",
        )
        assertEquals("cs-CZ", reply.language)
        assertEquals("start_navigation", reply.action)
        assertEquals("Karlštejn", reply.query)
        assertEquals("drive", reply.travelMode)
        assertEquals("google", reply.routeEngine)
        assertEquals("fastest", reply.routePreference)
        assertTrue(reply.onHighwayOnly)
        assertTrue(reply.sameSideOnly)
        assertFalse(reply.keepListening)
    }

    @Test fun parseVoiceReplyAppliesSafeDefaultsAndRejectsEmptySpeech() {
        val minimal = MapAssistant.parseVoiceReply(mapOf("spoken" to "Here is the place."), "en-US")
        assertEquals("none", minimal.action)
        assertEquals("en-US", minimal.language)
        assertEquals("", minimal.query)
        assertFalse(minimal.onHighwayOnly)
        assertFalse(minimal.sameSideOnly)

        assertFailsWith<IllegalStateException> {
            MapAssistant.parseVoiceReply(mapOf("spoken" to "   "), "en-US")
        }
    }

    @Test fun parsesNewVoiceSuperpowerFieldsAndClampsOffset() {
        val weather = MapAssistant.parseVoiceReply(
            mapOf(
                "spoken" to "Kontroluji počasí za hodinu.",
                "language" to "cs-CZ",
                "action" to "check_weather",
                "departureOffsetMinutes" to 60.0,
                "keepListening" to true,
            ),
            fallbackLanguage = "cs-CZ",
        )
        assertEquals("check_weather", weather.action)
        assertEquals(60, weather.departureOffsetMinutes)
        assertTrue(weather.keepListening)

        val transit = MapAssistant.parseVoiceReply(
            mapOf(
                "spoken" to "Hledám nejbližší zastávku domů.",
                "action" to "check_transit",
                "transitMode" to "NEAREST_STOP_TO",
                "query" to "home",
            ),
            fallbackLanguage = "cs-CZ",
        )
        assertEquals("check_transit", transit.action)
        assertEquals("nearest_stop_to", transit.transitMode)
        assertEquals("home", transit.query)

        val ctrl = MapAssistant.parseVoiceReply(
            mapOf(
                "spoken" to "Ztlumuji navigaci.",
                "action" to "nav_control",
                "controlCommand" to "MUTE",
                "departureOffsetMinutes" to -20.0,
            ),
            fallbackLanguage = "cs-CZ",
        )
        assertEquals("nav_control", ctrl.action)
        assertEquals("mute", ctrl.controlCommand)
        assertEquals(0, ctrl.departureOffsetMinutes)

        assertEquals("cs-CZ", MapAssistant.detectVoiceLanguage("Jake bude pocasi kdyz vyjedu za hodinu", "en-US"))
        assertEquals("cs-CZ", MapAssistant.detectVoiceLanguage("Z jakeho nastupiste jede tramvaj a nema zpozdeni", "en-US"))
        assertEquals("en-US", MapAssistant.detectVoiceLanguage("Check weather and traffic ahead", "cs-CZ"))
    }

    @Test fun resultPinClustersSupportsContinuousDoubleZoom() {
        val pts = listOf(
            LatLng(49.5938, 17.2509),
            LatLng(49.5940, 17.2512),
            LatLng(49.5941, 17.2510),
        )
        val clustered = ResultPinClusters.group(pts, 12.5)
        assertEquals(1, clustered.size)
        assertEquals(3, clustered.first().indices.size)
        val splitZoom = ResultPinClusters.expansionZoom(pts, 12.5)
        assertTrue(splitZoom > 12.5)
        assertTrue(ResultPinClusters.group(pts, 17.0).isEmpty())
    }

    @Test fun parsesInteractiveListAndFocusActions() {
        val focus = MapAssistant.parseVoiceReply(
            mapOf(
                "spoken" to "Ukazuji Shell na mapě.",
                "action" to "focus_result",
                "query" to "Shell",
                "resultIndex" to 2.0,
                "keepListening" to true,
            ),
            fallbackLanguage = "cs-CZ",
        )
        assertEquals("focus_result", focus.action)
        assertEquals("Shell", focus.query)
        assertEquals(2, focus.resultIndex)
        assertTrue(focus.keepListening)

        val list = MapAssistant.parseVoiceReply(
            mapOf("spoken" to "Otevírám seznam.", "action" to "show_list"),
            fallbackLanguage = "cs-CZ",
        )
        assertEquals("show_list", list.action)
    }

    @Test fun drivingEntranceParserRejectsEmployeeGatesAndPrefersCustomerParkingEntrance() {
        val santovka = Place(
            id = "santovka",
            name = "Galerie Šantovka",
            location = LatLng(49.5880, 17.2535),
            source = "google",
            category = "Shopping mall",
        )
        assertTrue(ArrivalHelp.isBigPlace("Supermarket", "Kaufland Olomouc"))
        assertTrue(ArrivalHelp.isBigPlace(santovka.category, santovka.name))

        val overpassJson = """
        {
          "elements": [
            {
              "type": "node", "id": 1, "lat": 49.5884, "lon": 17.2536,
              "tags": {"amenity": "parking_entrance", "access": "employees", "name": "Vjezd pro zaměstnance"}
            },
            {
              "type": "node", "id": 2, "lat": 49.5885, "lon": 17.2534,
              "tags": {"amenity": "parking", "name": "Zásobování Šantovka"}
            },
            {
              "type": "node", "id": 3, "lat": 49.5887, "lon": 17.2542,
              "tags": {"amenity": "parking_entrance", "access": "customers", "name": "Parkoviště Galerie Šantovka", "fee": "no"}
            }
          ]
        }
        """.trimIndent().toByteArray()

        val parsed = ArrivalHelp.parseDrivingEntrances(overpassJson, santovka)
        assertEquals(1, parsed.size)
        assertEquals("Parkoviště Galerie Šantovka", parsed.first().label)
        assertEquals("parking_entrance", parsed.first().kind)
    }
}
