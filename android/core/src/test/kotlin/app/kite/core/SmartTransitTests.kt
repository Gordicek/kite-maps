package app.kite.core

import kotlinx.coroutines.runBlocking
import kotlin.test.*

class SmartTransitTests {
    private val point = LatLng(49.59, 17.25)
    private val local = TransitProviderId.OBEHY_MOTIS
    private val global = TransitProviderId.TRANSITOUS
    private fun journey(provider: TransitProviderId, route: String, delay: Int = 0): TransitTrip {
        val time = 600_000L + delay * 60_000L
        return TransitTrip(time, time + 120_000L, 120.0, 0,
            listOf(TransitLeg(false, "BUS", route, fromName = "Tržnice", toName = "Nádraží",
                depart = time, delayMinutes = delay)), provider = provider)
    }

    @Test fun delayedLocalJourneyWinsAndSupplementSurvives() {
        val main = journey(local, "52", 4)
        val extra = journey(global, "FlixBus 77")
        val merged = SmartTransit.plans(TransitPage(listOf(main), provider = local),
            TransitPage(listOf(journey(global, "52"), extra)))
        assertEquals(setOf(main, extra), merged.trips.toSet())
        assertEquals(2, merged.trips.size)
    }

    @Test fun pairedPageTokensStayOnTheirOwnServer() {
        val a = encodeProviderCursor(local, "one:two:3")
        val b = encodeProviderCursor(global, "four:five")
        val result = SmartTransit.plans(TransitPage(listOf(journey(local, "22")), earlier = a, later = a),
            TransitPage(listOf(journey(global, "23")), earlier = b))
        assertEquals(a to b, SmartTransit.split(result.earlier))
        assertEquals(a, result.later)
        assertNull(SmartTransit.split("both:2:xyz"))
        assertNull(SmartTransit.split("both:9999999999999:abc"))
    }

    @Test fun boardDoesNotHideOppositeDirectionOrAdditionalCarrier() {
        val a = Transitous.Departure("5", "TRAM", null, null, "Nádraží", 180_000, 2,
            stopName = "Tržnice", provider = local)
        val b = a.copy(time = 60_000, delayMinutes = null, headsign = "Nadrazi", provider = global)
        val other = b.copy(headsign = "Centrum")
        val coach = b.copy(mode = "BUS", line = "FlixBus")
        assertEquals(listOf(other, coach, a), SmartTransit.departures(listOf(a), listOf(b, other, coach)))
    }

    @Test fun nearbyOppositePlatformsAndDifferentModesRemain() {
        val a = Transitous.Stop("a", null, "Tržnice", point, setOf(TransitLeg.Vehicle.TRAM), provider = local)
        val b = a.copy(id = "b", name = "Trznice", provider = global)
        val bus = b.copy(id = "c", vehicles = setOf(TransitLeg.Vehicle.BUS))
        val far = b.copy(id = "d", at = LatLng(49.591, 17.25))
        assertEquals(listOf(a, bus, far), SmartTransit.stops(listOf(a), listOf(b, bus, far)))
    }

    @Test fun eitherFeedCanFailIndependently() = runBlocking {
        assertEquals(9, SmartTransit.combine({ error("offline") }, { 9 }, Int::plus))
        assertEquals(8, SmartTransit.combine({ 8 }, { error("offline") }, Int::plus))
        assertEquals(17, SmartTransit.combine({ 8 }, { 9 }, Int::plus))
    }

    @Test fun skylineRequiresTerrainAndSeparatesPeaksAcrossNorth() {
        fun peak(id: Long, bearing: Double, angle: Double?, blocked: Boolean = false) =
            HorizonPeaks.Landmark(HorizonPeaks.Summit(id, "Peak", point, 900.0), 5000.0, bearing, angle, blocked)
        val best = peak(1, 359.0, 3.0)
        val east = peak(2, 90.0, 1.0)
        val candidates = listOf(peak(3, 1.0, 1.0), peak(4, 17.0, null), peak(5, 50.0, .1),
            peak(6, 70.0, 3.0, true), best, east)
        assertEquals(listOf(best, east), HorizonPeaks.skyline(candidates))
    }
}
