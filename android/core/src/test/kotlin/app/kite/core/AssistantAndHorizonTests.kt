package app.kite.core

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AssistantAndHorizonTests {
    @Test fun compatibleEndpointSupportsLocalOllamaAndKeepsCredentialsOutOfTheUrl() {
        val local = AiProfile(AiProvider.COMPATIBLE, "local-model", "ollama", "http://127.0.0.1:11434/v1/")
        assertTrue(local.valid)
        assertEquals("http://127.0.0.1:11434/v1/chat/completions", local.endpoint().toString())

        val compatible = AiProfile(AiProvider.COMPATIBLE, "model", "secret", "https://api.groq.com/openai/v1")
        assertEquals("https://api.groq.com/openai/v1/chat/completions", compatible.endpoint().toString())
        assertNull(AiProfile(AiProvider.COMPATIBLE, "model", "secret", "http://example.test/v1").endpoint())
        assertNull(AiProfile(AiProvider.COMPATIBLE, "model", "secret", "https://user:pass@example.test/v1").endpoint())
        assertFalse(AiProfile(AiProvider.GEMINI, "flash", "").valid)
    }

    @Test fun parsesGeminiAndChatCompletionsButIgnoresInvalidPlaceIndexes() {
        val gemini = Json.obj("""{"candidates":[{"content":{"parts":[{"text":"private","thought":true},{"text":"{\"ok\":true}"}]}}]}""")
        assertEquals(true, MapAssistant.answer(AiProvider.GEMINI, assertNotNull(gemini))?.get("ok"))

        val payload = Json.write(mapOf("choices" to listOf(mapOf("message" to mapOf("content" to
            """{"matches":[{"index":1,"reason":"A"},{"index":9,"reason":"Invalid"},{"index":1,"reason":"Duplicate"},{"index":0.5,"reason":"Fractional"},{"index":0,"reason":"B"}]}"""
        )))))
        val answer = assertNotNull(MapAssistant.answer(AiProvider.OPENROUTER, assertNotNull(Json.obj(payload))))
        assertEquals(listOf(AssistantMatch(1, "A"), AssistantMatch(0, "B")), MapAssistant.parseMatches(answer, 2))
    }

    @Test fun aiHintStartsAtFourWordsAndExplicitDetourTakesPrecedence() {
        assertFalse(MapAssistant.suggest("   dobrá   káva   tady "))
        assertTrue(MapAssistant.suggest("dobrá káva na cestě"))
        assertEquals(5, MapAssistant.explicitLimit("dobrá káva nebo WC, max +5 min zajížďka"))
        assertEquals(3, MapAssistant.explicitLimit("coffee within 3-minute detour"))
        assertNull(MapAssistant.explicitLimit("a café open for another 30 minutes"))
    }

    @Test fun requestsForTheNearestShellKeepTheBrandAndSortByProximity() {
        val raw = mapOf("terms" to listOf("fuel stations"))
        val intent = MapAssistant.queryFromAnswer("najdi mi nejbližší Shell benzínku", raw, "cs-CZ")
        fun place(name: String) = Place(name, name, LatLng(49.0, 17.0), "osm", category = "Fuel station")
        assertTrue(intent.nearest)
        assertTrue(intent.matches(place("Shell Olomouc")))
        assertFalse(intent.matches(place("ORLEN Olomouc")))
        assertFalse(intent.matches(place("Shellfish")))
        assertEquals("Shell fuel station", intent.terms.first())
    }

    @Test fun aBoulderingRequestUsesLocalAndInternationalTerms() {
        val intent = MapAssistant.queryFromAnswer("najdi mi boulder lezeckou stěnu v okolí", emptyMap(), "cs-CZ")
        assertTrue(intent.climbingGym)
        assertTrue("lezecká stěna" in intent.terms)
        assertTrue("rock climbing gym" in intent.terms)
        assertTrue(intent.matches(Place("1", "Hangar", LatLng(49.0, 17.0), "osm", category = "Rock climbing gym")))
        assertFalse(intent.matches(Place("2", "Sport Shop", LatLng(49.0, 17.0), "osm", category = "Sporting goods")))
    }

    @Test fun matrixSubtractsTheBaselineForEachCandidate() {
        val response = """{"code":"Ok","durations":[[120,2,160,1],[2,30,1,80],[0,2,90,1],[2,0,1,null]]}"""
        assertEquals(listOf(50.0, null), OSRM.parseDetours(response.toByteArray(), 2, individualEntries = true))
    }

    @Test fun horizonWrapsNorthAndScreensPeaksBehindHigherTerrain() {
        assertEquals(3.0, HorizonPeaks.relativeBearing(1.0, 358.0))
        assertEquals(-3.0, HorizonPeaks.relativeBearing(358.0, 1.0))
        val at = LatLng(49.0, 17.0)
        val summit = HorizonPeaks.Summit(1L, "Peak", LatLng(49.1, 17.0), 800.0)
        assertFalse(HorizonPeaks.landmark(at, 200.0, summit, listOf(5700.0 to 310.0)).screened)
        assertTrue(HorizonPeaks.landmark(at, 200.0, summit, listOf(5700.0 to 700.0)).screened)
    }

    @Test fun horizonParsesNamedOsmPeaksInTheAppLanguage() {
        val raw = """{"elements":[{"id":123,"lat":49.00,"lon":17.02,"tags":{"name":"Hill","name:cs":"Hora","ele":"715 m"}}]}"""
        assertEquals(HorizonPeaks.Summit(123L, "Hora", LatLng(49.0, 17.02), 715.0),
            HorizonPeaks.parse(raw.toByteArray(), "cs-CZ").single())
    }

    @Test fun cameraProjectionUsesBearingElevationAndDeclinationTogether() {
        // Device right points east, the top points up and the rear camera points north.
        val matrix = listOf(1.0, 0.0, 0.0, 0.0, 0.0, -1.0, 0.0, 1.0, 0.0)
        val pose = HorizonPeaks.Pose(matrix, declination = 5.0)
        assertEquals(HorizonPeaks.ViewPoint(.5, .5), HorizonPeaks.project(5.0, 0.0, pose, .6, .9))
        val peak = assertNotNull(HorizonPeaks.project(15.0, 8.0, pose, .6, .9))
        assertTrue(peak.x > .5)
        assertTrue(peak.y < .5)
        assertNull(HorizonPeaks.project(185.0, 0.0, pose, .6, .9))
    }

    @Test fun commonRequestsCanStartMapSearchWithoutWaitingForTheModel() {
        assertTrue(MapAssistant.quickQuery("najdi mi boulder lezeckou stěnu v okolí", "cs")?.climbingGym == true)
        assertEquals("Shell", MapAssistant.quickQuery("nejbližší čerpací stanice Shell", "cs")?.requiredName)
        assertNull(MapAssistant.quickQuery("boulder centrum nebo restaurace", "cs"))
    }
}
