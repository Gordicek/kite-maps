package app.kite

import app.kite.core.*
import org.junit.Test
import org.junit.Assert.*

class SavedTransitProviderTest {
    private val from = Place("from", "Opava", LatLng(49.9387, 17.9026), "pin")
    private val to = Place("to", "Olomouc", LatLng(49.5938, 17.2509), "pin")

    @Test fun backupRoundTripKeepsTheMotisAndNativeIdentities() {
        val leg = TransitLeg(false, "TRAM", "4", provider = TransitProviderId.OBEHY_MOTIS, tripId = "motis-trip",
            obehyTripId = "jdf:trip:native", obehyServiceDate = "2026-12-08", obehyRouteId = "jdf:route:4",
            calls = listOf(TransitCall("start", "Start", from.location, null, null, sequence = 6, requestStop = true)))
        val trip = TransitTrip(null, null, 0.0, 0, listOf(leg), itineraryId = "cursor", provider = TransitProviderId.OBEHY_MOTIS)
        val saved = SavedPlan("Transit", listOf(from, to), TravelMode.WALK, transit = true, offlineTrip = trip)
        val restored = requireNotNull(SavedPlan.fromMap(saved.toMap())?.offlineTrip)
        assertEquals(TransitProviderId.OBEHY_MOTIS, restored.provider)
        assertEquals("cursor", restored.itineraryId)
        assertEquals(leg, restored.rides.single())
    }

    @Test fun oldBackupWithoutSourceStillOpensAsAnOfflineTimetable() {
        val legacyTrip = mapOf("durationSeconds" to 600.0,
            "legs" to listOf(mapOf("mode" to "BUS", "line" to "12", "tripId" to "old")))
        val saved = SavedPlan("Transit", listOf(from, to), TravelMode.WALK, transit = true)
        val restored = requireNotNull(SavedPlan.fromMap(saved.toMap() + ("offlineTrip" to legacyTrip))?.offlineTrip)
        assertEquals(TransitProviderId.OFFLINE, restored.provider)
        assertEquals(TransitProviderId.OFFLINE, restored.rides.single().provider)
        assertEquals("12", restored.rides.single().line)
    }
}
