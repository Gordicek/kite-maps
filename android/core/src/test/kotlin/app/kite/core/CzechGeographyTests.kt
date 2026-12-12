package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CzechGeographyTests {
    @Test fun verificationCitiesClassifyCorrectly() {
        // Inside
        assertTrue(CzechGeography.isInCzechia(LatLng(49.9387, 17.9026)), "Opava")
        assertTrue(CzechGeography.isInCzechia(LatLng(49.5938, 17.2509)), "Olomouc")
        assertTrue(CzechGeography.isInCzechia(LatLng(49.883, 17.878)), "Branka u Opavy")
        assertTrue(CzechGeography.isInCzechia(LatLng(49.8209, 18.2625)), "Ostrava")
        assertTrue(CzechGeography.isInCzechia(LatLng(50.0750, 14.4375)), "Prague")
        assertTrue(CzechGeography.isInCzechia(LatLng(49.1951, 16.6082)), "Brno")
        assertTrue(CzechGeography.isInCzechia(LatLng(49.5764, 18.7646)), "Jablunkov")
        assertTrue(CzechGeography.isInCzechia(LatLng(50.2239, 12.1950)), "Aš")
        assertTrue(CzechGeography.isInCzechia(LatLng(48.7590, 16.8820)), "Břeclav")
        // Outside
        assertFalse(CzechGeography.isInCzechia(LatLng(48.1486, 17.1077)), "Bratislava")
        assertFalse(CzechGeography.isInCzechia(LatLng(48.3069, 14.2858)), "Linz")
        assertFalse(CzechGeography.isInCzechia(LatLng(48.5667, 13.4319)), "Passau")
        assertFalse(CzechGeography.isInCzechia(LatLng(50.0919, 18.2194)), "Racibórz")
        assertFalse(CzechGeography.isInCzechia(LatLng(50.4347, 16.6544)), "Kłodzko")
        assertFalse(CzechGeography.isInCzechia(LatLng(50.8961, 14.8067)), "Zittau")
        assertFalse(CzechGeography.isInCzechia(LatLng(49.2231, 18.7394)), "Žilina (SK)")
        assertFalse(CzechGeography.isInCzechia(LatLng(48.2082, 16.3738)), "Vienna (AT)")
        assertFalse(CzechGeography.isInCzechia(LatLng(51.0504, 13.7373)), "Dresden (DE)")
        assertFalse(CzechGeography.isInCzechia(LatLng(50.2649, 19.0238)), "Katowice (PL)")
    }

    @Test fun domesticAndTouchesChecksUseBothEndpoints() {
        val prague = LatLng(50.0750, 14.4375)
        val brno = LatLng(49.1951, 16.6082)
        val vienna = LatLng(48.2082, 16.3738)
        assertTrue(CzechGeography.isDomesticCzech(prague, brno))
        assertFalse(CzechGeography.isDomesticCzech(prague, vienna))
        assertTrue(CzechGeography.touchesCzechia(prague, vienna))
        assertFalse(CzechGeography.touchesCzechia(vienna, LatLng(48.23, 16.34)))
    }

    @Test fun boxIntersectsMatchesViewports() {
        assertTrue(CzechGeography.boxIntersectsCzechia(Box(48.5, 12.0, 51.1, 18.9)))
        assertTrue(CzechGeography.boxIntersectsCzechia(Box(49.59, 17.24, 49.60, 17.26)), "Olomouc viewport")
        assertFalse(CzechGeography.boxIntersectsCzechia(Box(47.0, 15.0, 48.0, 16.5)), "Lower Austria")
        assertFalse(CzechGeography.boxIntersectsCzechia(Box(50.5, 19.5, 51.5, 20.5)), "Silesia east of Poland")
    }

    @Test fun extremePointsStayInsideThePrecheckBox() {
        // Boundary vertices in the bundled Czech Office for Surveying geometry.
        assertTrue(CzechGeography.isInCzechia(LatLng(50.252402, 12.090571)))
        assertTrue(CzechGeography.isInCzechia(LatLng(49.550580, 18.859247)))
        assertTrue(CzechGeography.isInCzechia(LatLng(51.055700, 14.315578)))
        assertTrue(CzechGeography.isInCzechia(LatLng(48.551809, 14.333238)))
    }

    @Test fun providerChainAppliesPreferenceAndNoGoogle() {
        val opava = LatLng(49.9387, 17.9026)
        val olomouc = LatLng(49.5938, 17.2509)
        val vienna = LatLng(48.2082, 16.3738)
        val transitous = TransitProviderId.TRANSITOUS
        val google = TransitProviderId.GOOGLE
        val obehy = TransitProviderId.OBEHY_MOTIS
        assertEquals(listOf(obehy, transitous, google), TransitRouter.planChain(opava, olomouc, CzechTransitSource.BOTH, false))
        assertEquals(listOf(obehy, transitous), TransitRouter.planChain(opava, olomouc, CzechTransitSource.BOTH, true))
        assertEquals(listOf(transitous, google), TransitRouter.planChain(opava, vienna, CzechTransitSource.BOTH, false))
        assertEquals(listOf(obehy, transitous, google), TransitRouter.planChain(opava, olomouc, CzechTransitSource.OBEHY, false))
        assertEquals(listOf(obehy, transitous), TransitRouter.planChain(opava, olomouc, CzechTransitSource.OBEHY, true))
        assertEquals(listOf(transitous, google), TransitRouter.planChain(opava, vienna, CzechTransitSource.OBEHY, false))
        assertEquals(listOf(transitous), TransitRouter.planChain(vienna, opava, CzechTransitSource.TRANSITOUS, true))
    }

    @Test fun cursorHelpersNamespacePerProviderAndRoundTrip() {
        val encoded = encodeProviderCursor(TransitProviderId.TRANSITOUS, "LATER|2")
        assertEquals("transitous:LATER|2", encoded)
        assertEquals(TransitProviderId.TRANSITOUS to "LATER|2", decodeProviderCursor(encoded))
        assertEquals(TransitProviderId.OBEHY_MOTIS to "EARLIER|9", decodeProviderCursor("obehy-motis:EARLIER|9"))
        assertEquals(null, decodeProviderCursor("LATER|2"))
        assertEquals(null, decodeProviderCursor("google:LATER|2".replace("google", "unknown-provider")))
        assertEquals(null, decodeProviderCursor("transitous:"))
    }
}
