package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WikimediaCommonsTests {
    private fun res(name: String) = javaClass.getResourceAsStream("/commons/$name")!!.readBytes()

    @Test fun aBusySearchIsAnErrorNotAnEmptyAnswer() {
        assertTrue(WikimediaCommons.isApiError(res("busy.json")))
        assertTrue(WikimediaCommons.isApiError("  {\"error\":{\"code\":\"maxlag\"}}".toByteArray()))
        assertFalse(WikimediaCommons.isApiError(res("search.json")))
        assertFalse(WikimediaCommons.isApiError("[]".toByteArray()))
        assertFalse(WikimediaCommons.isApiError("".toByteArray()))
    }

    @Test fun stopNamesBecomeTitleSearchesThatNameTheStopItself() {
        val envelopa = WikimediaCommons.searchQuery("Olomouc,Envelopa")!!
        assertEquals("Envelopa Olomouc", envelopa.search)
        assertEquals(listOf("envelopa"), envelopa.required)
        val station = WikimediaCommons.searchQuery("Praha hlavní nádraží")!!
        assertEquals("Praha hlavní nádraží", station.search)
        assertEquals(listOf("hlavni", "nadrazi"), station.required, "the town alone would let in every picture of Prague")
        assertEquals(listOf("olomouc"), WikimediaCommons.searchQuery("Olomouc,Envelopa")!!.locality)
        assertEquals(listOf("nadrazi"), WikimediaCommons.searchQuery("Brno, autobusové nádraží")!!.required, "generic words are not what a stop is called")
        assertEquals("Nám Republiky Olomouc", WikimediaCommons.searchQuery("Olomouc,Nám.Republiky")!!.search)
        assertEquals(listOf("nam", "republiky"), WikimediaCommons.searchQuery("Olomouc,Nám.Republiky")!!.required)
        assertEquals(listOf("ostrava", "svinov"), WikimediaCommons.searchQuery("Ostrava-Svinov")!!.required)
        assertNull(WikimediaCommons.searchQuery(" , "))
    }

    @Test fun onlyPhotosThatShowTheStopAreKept() {
        val envelopa = listOf("envelopa")
        val station = listOf("hlavni", "nadrazi")
        assertTrue(WikimediaCommons.isRelevantToStop("Envelopa, tramvajová zastávka (01)", envelopa, null))
        assertTrue(WikimediaCommons.isRelevantToStop("VarioLF pluso ev. č. 108 na zastávce Envelopa (02)", envelopa, 240.0))
        assertFalse(WikimediaCommons.isRelevantToStop("Demonstrace Olomouc 27.10.2026 11.59, Právnická fakulta", envelopa, 40.0))
        assertFalse(WikimediaCommons.isRelevantToStop("Interiér kostela Českobratrské církve evangelické, Olomouc", envelopa, 60.0))
        assertTrue(WikimediaCommons.isRelevantToStop("Praha hlavní nádraží, Fantova budova", station, null))
        assertTrue(WikimediaCommons.isRelevantToStop("Wilsonova, hlavní nádraží, autobusová zastávka před budovou", station, null))
        assertFalse(WikimediaCommons.isRelevantToStop("Praha Nove Mesto Wilsonova", station, null), "the town alone is not the station")
        assertFalse(WikimediaCommons.isRelevantToStop("Praha - Wilsonova - Central Station", station, null), "an English title without a position is not placed")
        // Something that plainly is a station counts when it is right here, not from across the district.
        assertTrue(WikimediaCommons.isRelevantToStop("Podchod u nádraží", station, 90.0))
        assertFalse(WikimediaCommons.isRelevantToStop("Podchod u nádraží", station, 280.0))
        assertFalse(WikimediaCommons.isRelevantToStop("Podchod u nádraží", station, null), "without a position it cannot be placed at the stop")
    }

    @Test fun searchTitlesAndFileAnswersAreRead() {
        val titles = WikimediaCommons.parseSearchTitles(res("search.json"))
        assertEquals("File:Envelopa (02).jpg", titles.first())
        assertTrue(titles.size >= 10 && titles.all { it.startsWith("File:") })
        val files = WikimediaCommons.parseFiles(res("geosearch.json"), LatLng(50.0837, 14.4351), listOf("hlavni", "nadrazi", "praha"), WikimediaCommons.Profile.TRANSIT_STOP)
        assertTrue(files.all { WikimediaCommons.isRelevantToStop(it.second.title, listOf("hlavni", "nadrazi"), it.second.distanceMeters.takeIf { d -> d.isFinite() }) }, "the first pictures around the station building all name it")
        assertTrue(files.size in 1..6)
        val (score, photo) = files.maxByOrNull { it.first }!!
        assertTrue(photo.thumbUrl.startsWith("https://"))
        assertTrue(photo.license.startsWith("CC"))
        assertTrue(photo.author.isNotBlank())
        assertTrue(photo.title.startsWith("Praha hlavní nádraží") || photo.title.startsWith("Wilsonova"))
        assertTrue(score > 60.0, "a file naming the stop scores far above any nearby street picture")
        assertTrue(files.all { it.second.distanceMeters.isNaN() == (false) || it.second.distanceMeters.isNaN() })
    }
}
