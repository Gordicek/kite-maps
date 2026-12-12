package app.kite

import android.speech.SpeechRecognizer
import app.kite.core.LatLng
import app.kite.core.Place
import app.kite.core.TransitModeFilter
import app.kite.ui.DictationRetry
import app.kite.ui.bilingualAllowedLanguages
import app.kite.ui.interpolatedStopCardHeightPx
import app.kite.ui.nextDictationRetry
import app.kite.ui.normalizeDetectedSpeechLanguage
import app.kite.ui.outingSheetBackTarget
import app.kite.ui.shouldAcceptLanguageDetectionConfidence
import app.kite.ui.shouldSpringStopPillHeight
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

class AmbientPlacesTests {
    private val center = LatLng(49.6, 17.25)

    @Test fun refreshPreservesPublishedPinsAndAddsNewOnesWithStableRanks() {
        val cafe = Place("cafe", "Café", center, "google", category = "cafe")
        val market = Place("market", "Market", LatLng(49.603, 17.257), "google", reviewCount = 175)
        val shiftedCafe = cafe.copy(location = LatLng(49.6001, 17.2501), reviewCount = 30)
        val result = AmbientPlaces.merge(listOf(cafe), listOf(shiftedCafe, market), center, 1500.0, 5)

        assertEquals(listOf("market", "cafe"), result.map { it.id })
        assertEquals(center, result.last().location)
        assertEquals(1, AmbientPlaces.rank(result.last()))
        assertEquals(result, AmbientPlaces.merge(result, listOf(market), center, 1500.0, 5))
    }

    @Test fun movementRemovesPinsOnlyWhenTheyLeaveTheBufferedArea() {
        val kept = Place("kept", "Parking", center, "google")
        val outside = Place("outside", "Park", LatLng(49.7, 17.35), "google")
        val duplicate = kept.copy(id = "same parking")
        assertEquals(listOf(kept), AmbientPlaces.merge(listOf(kept, outside), listOf(duplicate), center, 2000.0, 5))
    }

    @Test fun oldPinsDoNotCrowdOutTheNewViewport() {
        val center = LatLng(48.21, 16.37)
        val old = (0..5).map { Place("old-$it", "Old $it", center.copy(lng = 16.355 + it * 0.001), "google") }
        val fresh = (0..3).map { Place("new-$it", "New $it", center.copy(lng = 16.37 + it * 0.001), "google") }
        val merged = AmbientPlaces.merge(old, fresh, center, 2000.0, 6)
        assertEquals(6, merged.size)
        assertTrue(merged.count { it.id.startsWith("new-") } >= 2)
    }

    @Test fun sameVisualSetDetectsUnchangedPinsAndRealChanges() {
        val a = listOf(
            Place("p1", "Cafe", center, "google", category = "cafe", reviewCount = 20),
            Place("p2", "Shell", LatLng(49.61, 17.26), "google", category = "gas", fuelPrice = "36.90"),
        )
        val sameCopy = a.map { it.copy() }
        assertTrue(AmbientPlaces.sameVisualSet(a, sameCopy))

        val renamed = listOf(a[0].copy(name = "Bistro"), a[1])
        assertTrue(!AmbientPlaces.sameVisualSet(a, renamed))

        val priceChanged = listOf(a[0], a[1].copy(fuelPrice = "35.50"))
        assertTrue(!AmbientPlaces.sameVisualSet(a, priceChanged))

        assertTrue(!AmbientPlaces.sameVisualSet(a, listOf(a[0])))
    }

    @Test fun ambientOpacityExpressionsAreValidSmoothInterpolations() {
        for (density in MapPoiDensity.entries) {
            for (reviewed in listOf(true, false)) {
                val iconOp = KiteMap.ambientIconOpacity(reviewed, density)
                val textOp = KiteMap.ambientTextOpacity(reviewed, density)
                assertTrue(iconOp.startsWith("""["interpolate",["linear"],["zoom"],"""))
                assertTrue(textOp.startsWith("""["interpolate",["linear"],["zoom"],"""))
                assertTrue(iconOp.endsWith(",1.0]"))
                assertTrue(textOp.endsWith(",1.0]"))
            }
        }
    }

    @Test fun preRouteCardStylesExposeMultipleDistinctPresets() {
        assertTrue(DirectionsCardStyle.entries.size >= 5)
        assertTrue(DirectionsCardStyle.CLEAN_VELA in DirectionsCardStyle.entries)
        assertTrue(DirectionsCardStyle.COMPACT_BAR in DirectionsCardStyle.entries)
        assertTrue(DirectionsCardStyle.SPLIT_DASHBOARD in DirectionsCardStyle.entries)
        assertTrue(DirectionsCardStyle.IMMERSIVE_GLASS in DirectionsCardStyle.entries)
        for (style in DirectionsCardStyle.entries) {
            assertTrue(style.en.isNotBlank() && style.cs.isNotBlank())
            assertTrue(style.subtitleEn.isNotBlank() && style.subtitleCs.isNotBlank())
        }
    }

    @Test fun voiceAiControlIsAvailableInAllModes() {
        assertEquals(MapControlMode.ALL, MapControlId.ASK_AI_VOICE.supportedModes)
    }

    @Test fun streamingWaveCoalescesFastQueriesWithoutFlicker() = runBlocking {
        val early = mutableListOf<List<String>>()
        val result = AmbientPlaces.collectStreamingWave(
            tasks = listOf(
                { delay(10); listOf("a") },
                { delay(20); listOf("b") },
                { delay(30); listOf("c") },
            ),
            coalesceWindowMs = 250L,
            onEarlyBatch = { early += it },
        )
        assertTrue(early.isEmpty())
        assertEquals(setOf("a", "b", "c"), result.toSet())
    }

    @Test fun streamingWavePublishesFastResultsBeforeSlowStraggler() = runBlocking {
        val early = mutableListOf<List<String>>()
        val result = AmbientPlaces.collectStreamingWave(
            tasks = listOf(
                { delay(10); listOf("fast1") },
                { delay(20); listOf("fast2") },
                { delay(260); listOf("slow") },
                { throw RuntimeException("network blip") },
            ),
            coalesceWindowMs = 80L,
            onEarlyBatch = { early += it },
        )
        assertEquals(1, early.size)
        assertEquals(setOf("fast1", "fast2"), early.first().toSet())
        assertEquals(setOf("fast1", "fast2", "slow"), result.toSet())
    }

    @Test fun streamingWaveHandlesEmptyAndSingleTaskGracefully() = runBlocking {
        var earlyCount = 0
        assertEquals(emptyList(), AmbientPlaces.collectStreamingWave<String>(emptyList(), onEarlyBatch = { earlyCount++ }))
        assertEquals(0, earlyCount)
        assertEquals(listOf("only"), AmbientPlaces.collectStreamingWave(listOf { listOf("only") }, onEarlyBatch = { earlyCount++ }))
        assertEquals(0, earlyCount)
    }

    @Test fun bilingualSpeechHelpersNormalizeAndIncludeCzechAndEnglish() {
        assertEquals(listOf("en-US", "cs-CZ"), bilingualAllowedLanguages("en-GB"))
        assertEquals(listOf("cs-CZ", "en-US"), bilingualAllowedLanguages("cs_CZ"))
        assertEquals(listOf("de-DE", "cs-CZ", "en-US"), bilingualAllowedLanguages("de_DE"))
        assertEquals("cs-CZ", normalizeDetectedSpeechLanguage("cs"))
        assertEquals("en-US", normalizeDetectedSpeechLanguage("en-AU"))
        assertNull(normalizeDetectedSpeechLanguage("   "))
        assertNull(normalizeDetectedSpeechLanguage(null))
    }

    @Test fun outingSheetBackCollapsesExpandedPlanToPeekAndDismissesOtherwise() {
        assertEquals(SheetDetent.PEEK, outingSheetBackTarget(SheetDetent.FULL, hasPlan = true))
        assertEquals(SheetDetent.PEEK, outingSheetBackTarget(SheetDetent.HALF, hasPlan = true))
        assertNull(outingSheetBackTarget(SheetDetent.PEEK, hasPlan = true))
        assertNull(outingSheetBackTarget(SheetDetent.FULL, hasPlan = false))
        assertNull(outingSheetBackTarget(SheetDetent.HALF, hasPlan = false))
    }

    @Test fun stopCardHeightInterpolationTracksEveryCardSizeSmoothly() {
        assertEquals(0f, interpolatedStopCardHeightPx(0, 200, 0.5f))
        assertEquals(240f, interpolatedStopCardHeightPx(240, 140, 0f))
        assertEquals(190f, interpolatedStopCardHeightPx(240, 140, 0.5f))
        assertEquals(190f, interpolatedStopCardHeightPx(240, 140, -0.5f))
        assertEquals(140f, interpolatedStopCardHeightPx(240, 140, 1.4f))
        assertEquals(240f, interpolatedStopCardHeightPx(240, null, 0.5f))
    }

    @Test fun stopPillHeightOnlySpringsOnProgrammaticPageJumps() {
        assertFalse(shouldSpringStopPillHeight(previousHeightPx = 0f, previousPage = 0, currentPage = 0, isScrollInProgress = false))
        assertFalse(shouldSpringStopPillHeight(previousHeightPx = 0f, previousPage = 0, currentPage = 2, isScrollInProgress = false))
        assertFalse(shouldSpringStopPillHeight(previousHeightPx = 320f, previousPage = 1, currentPage = 1, isScrollInProgress = false))
        assertFalse(shouldSpringStopPillHeight(previousHeightPx = 320f, previousPage = 1, currentPage = 2, isScrollInProgress = true))
        assertTrue(shouldSpringStopPillHeight(previousHeightPx = 320f, previousPage = 1, currentPage = 3, isScrollInProgress = false))
    }

    @Test fun dictationRetryDegradesMonotonicallyWithoutLooping() {
        // On-device bilingual ERROR_CLIENT -> network bilingual -> network single-language -> give up
        val step1 = nextDictationRetry(onDevice = true, hasAllowedLanguages = true, errorCode = SpeechRecognizer.ERROR_CLIENT, hasNetworkRecognizer = true)
        assertEquals(DictationRetry(preferOnDevice = false, keepAllowedLanguages = true), step1)
        val step2 = nextDictationRetry(onDevice = false, hasAllowedLanguages = true, errorCode = SpeechRecognizer.ERROR_CLIENT, hasNetworkRecognizer = true)
        assertEquals(DictationRetry(preferOnDevice = false, keepAllowedLanguages = false), step2)
        val step3 = nextDictationRetry(onDevice = false, hasAllowedLanguages = false, errorCode = SpeechRecognizer.ERROR_CLIENT, hasNetworkRecognizer = true)
        assertNull(step3)

        // On-device-only phone with bilingual failure -> retry single-language on-device -> give up
        val onDeviceOnly = nextDictationRetry(onDevice = true, hasAllowedLanguages = true, errorCode = SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, hasNetworkRecognizer = false)
        assertEquals(DictationRetry(preferOnDevice = true, keepAllowedLanguages = false), onDeviceOnly)
        assertNull(nextDictationRetry(onDevice = true, hasAllowedLanguages = false, errorCode = SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, hasNetworkRecognizer = false))

        // Non-recoverable speech errors never retry
        assertNull(nextDictationRetry(onDevice = true, hasAllowedLanguages = true, errorCode = SpeechRecognizer.ERROR_NO_MATCH, hasNetworkRecognizer = true))
        assertNull(nextDictationRetry(onDevice = true, hasAllowedLanguages = true, errorCode = SpeechRecognizer.ERROR_SPEECH_TIMEOUT, hasNetworkRecognizer = true))
    }

    @Test fun languageDetectionConfidenceFiltersLowConfidenceNoise() {
        assertTrue(shouldAcceptLanguageDetectionConfidence(-1))
        assertFalse(shouldAcceptLanguageDetectionConfidence(0))
        assertFalse(shouldAcceptLanguageDetectionConfidence(1))
        assertTrue(shouldAcceptLanguageDetectionConfidence(2))
        assertTrue(shouldAcceptLanguageDetectionConfidence(3))
    }

    @Test fun prominenceTierOrdersLandmarksAboveRegularAndUnreviewedPlaces() {
        val landmark = Place("l1", "Prague Castle", center, "google", category = "castle", rating = 4.8, reviewCount = 5000)
        val popular = Place("p1", "City Pharmacy", center, "google", category = "pharmacy", rating = 4.5, reviewCount = 65)
        val regular = Place("r1", "Corner Cafe", center, "google", category = "cafe", rating = 4.2, reviewCount = 8)
        val unreviewed = Place("u1", "Unnamed Bench", center, "osm", category = "misc")

        assertEquals(0, AmbientPlaces.prominenceTier(landmark))
        assertEquals(1, AmbientPlaces.prominenceTier(popular))
        assertEquals(2, AmbientPlaces.prominenceTier(regular))
        assertEquals(3, AmbientPlaces.prominenceTier(unreviewed))
    }

    @Test fun ambientSizeAndPopExpressionsKeepZoomAtTopLevel() {
        for (density in MapPoiDensity.entries) {
            for (reviewed in listOf(true, false)) {
                for (freshAlpha in listOf(1.0, 0.45)) {
                    val op = KiteMap.ambientIconOpacityWithPop(reviewed, density, freshAlpha)
                    assertTrue(op.startsWith("""["interpolate",["linear"],["zoom"],"""), op)
                    assertEquals(1, op.split("""["zoom"]""").size - 1, op)
                }
            }
        }
        for (freshScale in listOf(1.0, 0.85)) {
            val sz = KiteMap.ambientIconSizeWithPop(1.0, freshScale)
            assertTrue("""["interpolate",["linear"],["coalesce",["get","prominence"],0],0.0,0.78,8.0,1.3]""" in sz, sz)
        }
    }

    @Test fun transitModeFilterMatchesEveryVehicleKind() {
        val all = TransitModeFilter.entries.toSet()
        assertTrue(KiteMap.matchesTransitFilter("TRAM", all))
        assertFalse(KiteMap.matchesTransitFilter("BUS", emptySet()))
        assertTrue(KiteMap.matchesTransitFilter(null, setOf(TransitModeFilter.TRAIN)))

        assertTrue(KiteMap.matchesTransitFilter("REGIONAL_RAIL", setOf(TransitModeFilter.TRAIN)))
        assertFalse(KiteMap.matchesTransitFilter("TRAM", setOf(TransitModeFilter.TRAIN)))

        assertTrue(KiteMap.matchesTransitFilter("SUBWAY", setOf(TransitModeFilter.METRO)))
        assertTrue(KiteMap.matchesTransitFilter("METRO", setOf(TransitModeFilter.METRO)))
        assertFalse(KiteMap.matchesTransitFilter("BUS", setOf(TransitModeFilter.METRO)))

        assertTrue(KiteMap.matchesTransitFilter("TRAM", setOf(TransitModeFilter.TRAM)))
        assertTrue(KiteMap.matchesTransitFilter("BUS", setOf(TransitModeFilter.BUS)))
        assertTrue(KiteMap.matchesTransitFilter("TROLLEYBUS", setOf(TransitModeFilter.BUS)))
        assertTrue(KiteMap.matchesTransitFilter("FERRY", setOf(TransitModeFilter.FERRY)))
        assertTrue(KiteMap.matchesTransitFilter("FUNICULAR", setOf(TransitModeFilter.CABLE)))
        assertTrue(KiteMap.matchesTransitFilter("AERIAL_LIFT", setOf(TransitModeFilter.CABLE)))
        assertFalse(KiteMap.matchesTransitFilter("FUNICULAR", setOf(TransitModeFilter.TRAM)))
    }

    @Test fun selectedPinIsExcludedFromBaseLayerToPreventDoublePointer() {
        val indices = KiteMap.basePinIndices(total = 6, hidden = setOf(1, 4), activeIndex = 2)
        assertEquals(listOf(0, 3, 5), indices)
        assertFalse(2 in indices)
        assertEquals(listOf(0, 2, 3, 5), KiteMap.basePinIndices(total = 6, hidden = setOf(1, 4), activeIndex = null))
    }

    @Test fun cityBoundaryHidesOutsideBrowsePlaceSelection() {
        assertTrue(KiteMap.shouldShowCityBoundary(hasArea = true, isGuiding = false, hasSelected = true, hasStopSearch = false, hasTransitStop = false, hasDirections = false))
        assertFalse(KiteMap.shouldShowCityBoundary(hasArea = false, isGuiding = false, hasSelected = true, hasStopSearch = false, hasTransitStop = false, hasDirections = false))
        assertFalse(KiteMap.shouldShowCityBoundary(hasArea = true, isGuiding = false, hasSelected = false, hasStopSearch = false, hasTransitStop = false, hasDirections = false))
        assertFalse(KiteMap.shouldShowCityBoundary(hasArea = true, isGuiding = true, hasSelected = true, hasStopSearch = false, hasTransitStop = false, hasDirections = false))
        assertFalse(KiteMap.shouldShowCityBoundary(hasArea = true, isGuiding = false, hasSelected = true, hasStopSearch = true, hasTransitStop = false, hasDirections = false))
        assertFalse(KiteMap.shouldShowCityBoundary(hasArea = true, isGuiding = false, hasSelected = true, hasStopSearch = false, hasTransitStop = true, hasDirections = false))
        assertFalse(KiteMap.shouldShowCityBoundary(hasArea = true, isGuiding = false, hasSelected = true, hasStopSearch = false, hasTransitStop = false, hasDirections = true))
    }
}
