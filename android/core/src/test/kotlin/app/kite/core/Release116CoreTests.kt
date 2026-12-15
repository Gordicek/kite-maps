package app.kite.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Release116CoreTests {

    @Test
    fun wikimediaCommonsFiltersFreeLicensesOnly() {
        assertTrue(WikimediaCommons.isAllowedLicense("CC0"))
        assertTrue(WikimediaCommons.isAllowedLicense("Public domain"))
        assertTrue(WikimediaCommons.isAllowedLicense("PD-self"))
        assertTrue(WikimediaCommons.isAllowedLicense("CC BY 4.0"))
        assertTrue(WikimediaCommons.isAllowedLicense("CC BY-SA 3.0"))
        assertTrue(WikimediaCommons.isAllowedLicense("cc-by-sa-4.0"))

        assertFalse(WikimediaCommons.isAllowedLicense("CC BY-NC 4.0"))
        assertFalse(WikimediaCommons.isAllowedLicense("CC BY-ND 4.0"))
        assertFalse(WikimediaCommons.isAllowedLicense("All rights reserved"))
        assertFalse(WikimediaCommons.isAllowedLicense(""))
        assertFalse(WikimediaCommons.isAllowedLicense(null))
    }

    @Test
    fun wikimediaCommonsStripsHtmlAndParsesValidResponse() {
        assertEquals("Jan Novák", WikimediaCommons.stripHtml("<a href=\"https://example.org\">Jan &amp; Novák</a>").replace(" & ", " "))
        val json = """
            {
              "query": {
                "pages": {
                  "101": {
                    "pageid": 101,
                    "title": "File:Metro_Muzeum_entrance.jpg",
                    "coordinates": [{"lat": 50.0799, "lon": 14.4305}],
                    "imageinfo": [{
                      "mime": "image/jpeg",
                      "thumburl": "https://upload.wikimedia.org/thumb/muzeum.jpg",
                      "url": "https://upload.wikimedia.org/muzeum.jpg",
                      "descriptionurl": "https://commons.wikimedia.org/wiki/File:Metro_Muzeum_entrance.jpg",
                      "extmetadata": {
                        "LicenseShortName": {"value": "CC BY-SA 4.0"},
                        "Artist": {"value": "<a href=\"#\">ŠJů</a>"}
                      }
                    }]
                  },
                  "102": {
                    "pageid": 102,
                    "title": "File:Blocked_NonCommercial.jpg",
                    "coordinates": [{"lat": 50.0799, "lon": 14.4305}],
                    "imageinfo": [{
                      "mime": "image/jpeg",
                      "thumburl": "https://upload.wikimedia.org/thumb/nc.jpg",
                      "url": "https://upload.wikimedia.org/nc.jpg",
                      "extmetadata": {
                        "LicenseShortName": {"value": "CC BY-NC 4.0"},
                        "Artist": {"value": "Someone"}
                      }
                    }]
                  }
                }
              }
            }
        """.trimIndent().toByteArray()

        val photos = WikimediaCommons.parseFiles(
            data = json,
            origin = LatLng(50.0799, 14.4305),
            tokens = listOf("muzeum"),
            profile = WikimediaCommons.Profile.TRANSIT_STOP,
        ).map { it.second }
        assertEquals(1, photos.size)
        assertEquals("Metro Muzeum entrance", photos.first().title)
        assertEquals("ŠJů", photos.first().author)
        assertEquals("CC BY-SA 4.0", photos.first().license)
    }

    @Test
    fun chmiNowcastObservedTimelineAndCoverage() {
        assertTrue(ChmiNowcast.covers(50.0755, 14.4378)) // Prague
        assertFalse(ChmiNowcast.covers(51.5074, -0.1278)) // London

        val now = 1797179400_000L // 2026-12-13 16:30 UTC
        val html = """
            <a href="pacz2gmaps3.z_cappi020.20261213.1620.0.png">1620</a>
            <a href="pacz2gmaps3.z_cappi020.20261213.1630.0.png">1630</a>
            <a href="pacz2gmaps3.z_cappi020.20261213.1625.0.png">1625</a>
            <a href="pacz2gmaps3.z_cappi020.20261213.1200.0.png">old</a>
        """.trimIndent()
        val parsed = ChmiNowcast.observedIn(html, now, limit = 10)
        assertEquals(3, parsed.size)
        assertEquals("pacz2gmaps3.z_cappi020.20261213.1620.0.png", parsed[0].first)
        assertEquals("pacz2gmaps3.z_cappi020.20261213.1625.0.png", parsed[1].first)
        assertEquals("pacz2gmaps3.z_cappi020.20261213.1630.0.png", parsed[2].first)
    }

    @Test
    fun stationExitsBoardingAdviceAndTransferConfidence() {
        val northLeg = TransitLeg(
            isWalk = false,
            mode = "SUBWAY",
            line = "A",
            path = listOf(LatLng(50.0700, 14.4300), LatLng(50.0800, 14.4300)),
        )
        val front = StationExits.boardingAdvice(northLeg, LatLng(50.0810, 14.4301))
        val back = StationExits.boardingAdvice(northLeg, LatLng(50.0790, 14.4300))
        val middle = StationExits.boardingAdvice(northLeg, LatLng(50.0800, 14.4315))
        assertNotNull(front)
        assertEquals(StationExits.BoardingPosition.FRONT, front?.boarding)
        assertEquals(StationExits.BoardingPosition.BACK, back?.boarding)
        assertEquals(StationExits.BoardingPosition.MIDDLE, middle?.boarding)

        assertEquals(StationExits.TransferConfidence.RISKY, StationExits.transferConfidence(90))
        assertEquals(StationExits.TransferConfidence.TIGHT, StationExits.transferConfidence(180))
        assertEquals(StationExits.TransferConfidence.COMFORTABLE, StationExits.transferConfidence(360))
    }
}
