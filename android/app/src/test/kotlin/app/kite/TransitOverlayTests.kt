package app.kite

import app.kite.core.*
import org.junit.Test
import kotlin.test.*

class TransitOverlayTests {
    @Test fun noBusLeakWhenTramOnly() {
        val modes = setOf(TransitModeFilter.TRAM)
        assertTrue(KiteMap.matchesTransitFilter("TRAM", modes))
        assertFalse(KiteMap.matchesTransitFilter("BUS", modes))
        assertFalse(KiteMap.matchesTransitFilter("TROLLEYBUS", modes))
        val bus = Place("transit:1", "Centrum", LatLng(49.0, 17.0), "transitous", category = "bus stop")
        assertNull(KiteMap.filteredStop(bus, modes))
        assertNull(KiteMap.filteredStop(bus.copy(category = "Transit stop"), modes))
        val shared = bus.copy(transitModes = setOf(TransitLeg.Vehicle.BUS, TransitLeg.Vehicle.TRAM))
        assertEquals("tram stop", KiteMap.filteredStop(shared, modes)?.category)
        assertNull(KiteMap.filteredStop(shared, emptySet()))
        assertFalse(KiteMap.matchesTransitFilter("COACH", modes))
    }
    @Test fun allOffAndExplicitBus() {
        assertFalse(KiteMap.matchesTransitFilter("TRAM", emptySet()))
        assertTrue(KiteMap.matchesTransitFilter("TROLLEYBUS", setOf(TransitModeFilter.BUS)))
        assertTrue(KiteMap.matchesTransitFilter("BUS", setOf(TransitModeFilter.BUS)))
    }
}
