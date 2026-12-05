package app.kite.core

import java.time.LocalDateTime
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AssistantOutingTests {
    private val now = LocalDateTime.of(2026, 12, 5, 9, 0)
    private val cafe = Place("cafe", "Kavárna", LatLng(49.0, 17.0), "osm")

    @Test fun resolvesTripDateModeAndBudget() {
        val request = AssistantOuting.parseRequest(
            mapOf("area" to "Olomouc", "mode" to "bike", "date" to "2026-12-06", "time" to "11:30",
                "minutes" to 130, "loop" to true, "terms" to listOf("Park", "park", "oběd")), "cs", now,
        )
        assertEquals(TravelMode.BIKE, request.mode)
        assertEquals(130, request.budgetMinutes)
        assertEquals(listOf("Park", "oběd"), request.terms)
        assertEquals(now.plusDays(1).plusHours(2).plusMinutes(30), request.departure)
        assertTrue(request.loop)
    }

    @Test fun outputKeepsOnlyRealStopsAndBoundsVisitTime() {
        val stops = AssistantOuting.parseStops(
            mapOf("stops" to listOf(
                mapOf("index" to 7), mapOf("index" to 0.1), mapOf("index" to 0, "visitMinutes" to 300), mapOf("index" to 0),
            )), listOf(cafe),
        )
        assertEquals(listOf(AssistantOuting.Candidate(cafe, 180)), stops)
    }

    @Test fun openingUsesHoursForThePlannedDate() {
        val place = cafe.copy(hours = listOf("Saturday: 9:00 – 5:00 PM", "Neděle: Zavřeno"))
        assertEquals(AssistantOuting.Opening.OPEN, AssistantOuting.opening(place, now, now.plusHours(1)))
        assertEquals(AssistantOuting.Opening.CLOSED, AssistantOuting.opening(place, now.plusHours(7), now.plusHours(9)))
        assertEquals(AssistantOuting.Opening.CLOSED, AssistantOuting.opening(place, now.plusDays(1), now.plusDays(1).plusHours(1)))
        assertEquals(AssistantOuting.Opening.UNKNOWN, AssistantOuting.opening(place, now.plusDays(2), now.plusDays(2).plusHours(1)))
    }

    @Test fun catalogFindsGeminiTextModelsAndResolvesCompatibleUrl() {
        val payload = assertNotNull(Json.obj("""{"models":[
            {"name":"models/gemini-flash","displayName":"Flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/embedding","supportedGenerationMethods":["embedContent"]}]}"""))
        assertEquals(listOf(AssistantModel("gemini-flash", "Flash")), MapAssistant.parseModelList(AiProvider.GEMINI, payload))
        val profile = AiProfile(AiProvider.COMPATIBLE, "", "key", "https://example.test/ai/v1/chat/completions")
        assertTrue(profile.canListModels)
        assertEquals("https://example.test/ai/v1/models", profile.modelListEndpoint().toString())
    }

    @Test fun wikipediaGuidePrefersRelevantChaptersAndSkipsReferences() {
        val detail = "Podrobnosti o historii a architektuře místa, které se dají přečíst přímo z karty."
        val article = PlaceReference.article("Katedrála", "https://cs.wikipedia.org/?curid=1",
            "Úvod.\n\n== Historie ==\n$detail\n\n== Reference ==\n$detail")
        assertEquals("Úvod.", article.extract)
        assertEquals(listOf("Historie"), article.chapters.map { it.title })
    }
}
