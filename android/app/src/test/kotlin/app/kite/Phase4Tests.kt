package app.kite

import app.kite.core.AssistantOuting
import app.kite.core.LatLng
import app.kite.core.MapAssistant
import app.kite.core.Place
import app.kite.core.TravelMode
import app.kite.ui.SettingsScreen
import app.kite.ui.searchSettings
import app.kite.ui.shortcutBentoRowSizes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class Phase4Tests {

    private fun place(id: String, name: String, lat: Double = 50.08, lng: Double = 14.43) =
        Place(id = id, name = name, location = LatLng(lat, lng), source = "osm")

    @Test
    fun `outing startFromStop updates origin and trims completed stops`() {
        val origin = place("start", "Start")
        val s1 = place("s1", "Karlův most", 50.0865, 14.4114)
        val s2 = place("s2", "Pražský hrad", 50.0909, 14.4005)
        val s3 = place("s3", "Petřín", 50.0835, 14.3951)
        val finish = place("fin", "Hlavní nádraží", 50.0831, 14.4351)
        val now = LocalDateTime.of(2026, 12, 9, 14, 0)
        val draft = OutingPlanner.Draft(
            title = "Prague walk",
            request = AssistantOuting.Request(
                area = "Praha",
                start = null,
                finish = "Hlavní nádraží",
                mode = TravelMode.WALK,
                departure = now,
                budgetMinutes = 180,
                terms = listOf("sights"),
                loop = false,
            ),
            start = origin,
            finish = finish,
            visits = listOf(
                AssistantOuting.Candidate(s1, 20),
                AssistantOuting.Candidate(s2, 45),
                AssistantOuting.Candidate(s3, 30),
            ),
            transitMode = true,
        )

        val fromMiddle = draft.startFromStop(0, now = now)
        assertEquals(s1.id, fromMiddle?.start?.id)
        assertEquals(listOf(s2.id, s3.id), fromMiddle?.visits?.map { it.place.id })
        assertEquals(finish.id, fromMiddle?.finish?.id)
        assertTrue(fromMiddle?.transitMode == true)

        val fromLastWithFinish = draft.startFromStop(2, now = now)
        assertEquals(s3.id, fromLastWithFinish?.start?.id)
        assertTrue(fromLastWithFinish?.visits?.isEmpty() == true)
        assertEquals(finish.id, fromLastWithFinish?.finish?.id)

        val noFinish = draft.copy(finish = null)
        assertNull(noFinish.startFromStop(2, now = now))
    }

    @Test
    fun `shortcut bento row sizes cover all counts without orphan holes`() {
        assertEquals(emptyList<Int>(), shortcutBentoRowSizes(0))
        assertEquals(listOf(1), shortcutBentoRowSizes(1))          // total 3 = 2 + 1 wide
        assertEquals(listOf(2), shortcutBentoRowSizes(2))          // total 4 = 2 + 2
        assertEquals(listOf(3), shortcutBentoRowSizes(3))          // total 5 = 2 + 3
        assertEquals(listOf(2, 2), shortcutBentoRowSizes(4))       // total 6 = 2 + 2 + 2
        assertEquals(listOf(3, 2), shortcutBentoRowSizes(5))       // total 7 = 2 + 3 + 2
        assertEquals(listOf(3, 3), shortcutBentoRowSizes(6))       // total 8 = 2 + 3 + 3
        assertEquals(listOf(3, 2, 2), shortcutBentoRowSizes(7))    // total 9 = 2 + 3 + 2 + 2

        for (count in 0..20) {
            val rows = shortcutBentoRowSizes(count)
            assertEquals("Sum mismatch for customCount=$count", count, rows.sum())
            if (count >= 2) {
                assertFalse("Orphan 1-tile row found for customCount=$count: $rows", rows.any { it == 1 })
            }
            assertTrue("Row size outside 1..3 for customCount=$count: $rows", rows.all { it in 1..3 })
        }
    }

    @Test
    fun `voice language detection recognizes Czech missed transit scenario without diacritics`() {
        val detected = MapAssistant.detectVoiceLanguage(
            "Jdu pesky, ujela mi tramvaj, jak se dostanu na nadrazi?",
            fallbackTag = "en-US",
        )
        assertEquals("cs-CZ", detected)
    }

    @Test
    fun `settings search includes simple mode while keeping technical targets reachable`() {
        val simpleHits = searchSettings("simple")
        assertTrue(simpleHits.any { it.screen == SettingsScreen.MENU && it.en == "Simple mode" })
        assertTrue(searchSettings("fps").any { it.screen == SettingsScreen.MAP })
        assertTrue(searchSettings("valhalla").any { it.screen == SettingsScreen.PRIVACY })
    }
}
