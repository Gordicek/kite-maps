package app.kite.core

import kotlin.test.*

class AutoRouteMergeTests {
    private fun route(
        pts: List<LatLng>,
        distance: Double,
        typical: Double,
        traffic: Double? = null,
        source: String = "mapbox",
        hasTrafficSegs: Boolean = false,
    ) = Route(
        mode = TravelMode.DRIVE,
        polyline = pts,
        distanceMeters = distance,
        typicalSeconds = typical,
        trafficSeconds = traffic,
        summary = source,
        maneuvers = mutableListOf(),
        trafficSpans = if (hasTrafficSegs) listOf(TrafficSpan(1, 0.0, distance)) else emptyList(),
        source = source,
    )

    @Test fun deduplicatesIdenticalRoutesAcrossMapboxAndGoogleAndKeepsDistinctOnes() {
        val north = listOf(LatLng(49.938, 17.902), LatLng(49.965, 17.950), LatLng(49.985, 18.020), LatLng(49.990, 18.100))
        val northNear = listOf(LatLng(49.938, 17.902), LatLng(49.9653, 17.9502), LatLng(49.9852, 18.0201), LatLng(49.990, 18.100))
        val south = listOf(LatLng(49.938, 17.902), LatLng(49.910, 17.960), LatLng(49.920, 18.040), LatLng(49.990, 18.100))

        val mbNorth = route(north, 15_000.0, 900.0, traffic = 940.0, source = "mapbox", hasTrafficSegs = true)
        val gNorth = route(northNear, 15_100.0, 910.0, traffic = 950.0, source = "google")
        val gSouth = route(south, 16_200.0, 860.0, traffic = 870.0, source = "google")

        assertTrue(Directions.samePhysicalRoute(mbNorth, gNorth))
        assertFalse(Directions.samePhysicalRoute(mbNorth, gSouth))

        val merged = Directions.deduplicateAndRank(listOf(mbNorth, gNorth, gSouth))
        assertEquals(2, merged.size)
        // Fastest route (Google south) automatically selected first, while Mapbox richer north duplicate is kept once.
        assertEquals("google", merged[0].source)
        assertEquals("mapbox", merged[1].source)
    }
}
